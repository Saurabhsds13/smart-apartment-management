-- =============================================================================
-- V16__invoices.sql - generated invoices and their charge lines
-- (task 23.2; Req 8.5, 8.6, 8.9, 8.10, 22.5, BR2, BR11, BR12)
-- =============================================================================
--
-- invoices       - one row per (Society, Flat, billing period) produced by an invoice run. Carries
--                  the total, a lifecycle status, and `rule_snapshot`: the applied charge-rule
--                  versions and the calculation inputs (Req 8.6, BR11).
-- invoice_lines  - the charge lines of an invoice. Each line references the charge-rule version it
--                  came from and stores its own `calc_input` snapshot (design "Versioning and
--                  snapshots").
--
-- billing_period is the calendar month as text 'YYYY-MM' (design: "e.g. 2025-04"); a CHECK keeps
-- the format canonical so equality/uniqueness and lexical ordering are both exact.
--
-- Money (Req 8.9, 8.10, 22.1, 22.5, RD6): NUMERIC(19,2), never floating point.
--   * Every line amount is >= 0 and is a magnitude. `line_type` gives its direction:
--       charge, adjustment_increase  -> added to the total
--       discount, adjustment_decrease -> deducted from the total
--     so authorized discounts/adjustments are explicit lines, never silent (design "Per rule
--     type"), while every stored line stays >= 0 (Req 8.10).
--   * invoice.total = sum(added lines) - sum(deducted lines), computed by the charge engine from
--     already-rounded lines (Req 22.5); total >= 0 (Req 8.10). The engine clamps deductions so a
--     rule's net contribution never drops below zero.
--
-- Integrity:
--   * (society_id, flat_id) -> flats(society_id, id), (society_id, invoice_id) ->
--     invoices(society_id, id), (society_id, rule_version_id) -> charge_rule_versions(society_id, id):
--     every reference stays inside the SAME society. All RESTRICT: billed flats, rule versions with
--     invoice lines, and invoices themselves cannot be deleted.
--   * UNIQUE (society_id, flat_id, billing_period): at most one invoice per flat and period
--     (Req 8.11, BR2) - the storage backstop for the run-level guard (task 23.3).
--   * Issued invoices are never recalculated (Req 8.7, BR12): trg_invoices_protect_issued rejects
--     DELETE and any UPDATE of the billed facts (society, flat, period, total, snapshot, created_at);
--     only status/version/updated_at may change (payments, task 25.x). invoice_lines are fully
--     append-only (trg_invoice_lines_immutable).
--   * version supports optimistic locking of concurrent status updates (design "Optimistic locking").
--
-- TENANT-OWNED, V5 convention: NOT NULL society_id FK, ENABLE + FORCE RLS, tenant_isolation
-- policy. Runtime-role DML grants come from ALTER DEFAULT PRIVILEGES (infra/db-init).
-- =============================================================================

CREATE TABLE invoices (
    id                   UUID           NOT NULL DEFAULT uuid_generate_v7(),
    society_id           UUID           NOT NULL,
    flat_id              UUID           NOT NULL,
    billing_period       TEXT           NOT NULL,
    total                NUMERIC(19,2)  NOT NULL,
    status               TEXT           NOT NULL DEFAULT 'issued',
    rule_snapshot        JSONB          NOT NULL,
    generated_by_user_id UUID           NULL,
    version              BIGINT         NOT NULL DEFAULT 0,
    created_at           TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at           TIMESTAMPTZ    NOT NULL DEFAULT now(),

    CONSTRAINT pk_invoices PRIMARY KEY (id),
    CONSTRAINT fk_invoices_society FOREIGN KEY (society_id) REFERENCES societies(id),
    CONSTRAINT fk_invoices_flat_same_society
        FOREIGN KEY (society_id, flat_id) REFERENCES flats (society_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_invoices_generated_by FOREIGN KEY (generated_by_user_id) REFERENCES users(id),
    -- Target for the invoice_lines composite FK (same-society guarantee).
    CONSTRAINT uq_invoices_society_id UNIQUE (society_id, id),
    -- Req 8.11, BR2: no duplicate invoice for a flat and period.
    CONSTRAINT uq_invoices_society_flat_period UNIQUE (society_id, flat_id, billing_period),
    CONSTRAINT ck_invoices_billing_period CHECK (billing_period ~ '^[0-9]{4}-(0[1-9]|1[0-2])$'),
    -- Req 8.10: the total is never negative.
    CONSTRAINT ck_invoices_total_non_negative CHECK (total >= 0),
    CONSTRAINT ck_invoices_status CHECK (status IN ('issued', 'partially_paid', 'paid', 'void')),
    CONSTRAINT ck_invoices_rule_snapshot_object CHECK (jsonb_typeof(rule_snapshot) = 'object'),
    CONSTRAINT ck_invoices_version CHECK (version >= 0)
);

-- Tenant-first lookups (design IX): a run's invoices, a flat's invoices.
CREATE INDEX ix_invoices_society_period ON invoices (society_id, billing_period);
CREATE INDEX ix_invoices_society_flat ON invoices (society_id, flat_id);

CREATE TRIGGER trg_invoices_set_updated_at
    BEFORE UPDATE ON invoices FOR EACH ROW EXECUTE FUNCTION set_updated_at();

-- Issued invoices are never recalculated, re-targeted, or removed (Req 8.7, BR12).
CREATE OR REPLACE FUNCTION invoices_protect_issued()
RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'invoices cannot be deleted (Req 8.7, BR12)'
            USING ERRCODE = 'restrict_violation';
    END IF;
    IF NEW.society_id     IS DISTINCT FROM OLD.society_id
       OR NEW.flat_id        IS DISTINCT FROM OLD.flat_id
       OR NEW.billing_period IS DISTINCT FROM OLD.billing_period
       OR NEW.total          IS DISTINCT FROM OLD.total
       OR NEW.rule_snapshot  IS DISTINCT FROM OLD.rule_snapshot
       OR NEW.created_at     IS DISTINCT FROM OLD.created_at THEN
        RAISE EXCEPTION 'the billed facts of an issued invoice cannot be changed (Req 8.7, BR12)'
            USING ERRCODE = 'restrict_violation';
    END IF;
    RETURN NEW;
END;
$$;

COMMENT ON FUNCTION invoices_protect_issued() IS
    'BEFORE UPDATE OR DELETE guard for invoices: rejects DELETE and any change to society, flat, '
    'billing period, total, rule snapshot or creation time; only status/version/updated_at may '
    'change (Req 8.7, BR12).';

CREATE TRIGGER trg_invoices_protect_issued
    BEFORE UPDATE OR DELETE ON invoices
    FOR EACH ROW
    EXECUTE FUNCTION invoices_protect_issued();

CREATE TABLE invoice_lines (
    id              UUID           NOT NULL DEFAULT uuid_generate_v7(),
    society_id      UUID           NOT NULL,
    invoice_id      UUID           NOT NULL,
    line_no         INTEGER        NOT NULL,
    line_type       TEXT           NOT NULL,
    description     TEXT           NOT NULL,
    amount          NUMERIC(19,2)  NOT NULL,
    rule_version_id UUID           NOT NULL,
    calc_input      JSONB          NOT NULL,
    created_at      TIMESTAMPTZ    NOT NULL DEFAULT now(),

    CONSTRAINT pk_invoice_lines PRIMARY KEY (id),
    CONSTRAINT fk_invoice_lines_society FOREIGN KEY (society_id) REFERENCES societies(id),
    CONSTRAINT fk_invoice_lines_invoice_same_society
        FOREIGN KEY (society_id, invoice_id) REFERENCES invoices (society_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_invoice_lines_rule_version_same_society
        FOREIGN KEY (society_id, rule_version_id)
        REFERENCES charge_rule_versions (society_id, id) ON DELETE RESTRICT,
    CONSTRAINT uq_invoice_lines_invoice_line_no UNIQUE (invoice_id, line_no),
    CONSTRAINT ck_invoice_lines_line_no CHECK (line_no >= 1),
    CONSTRAINT ck_invoice_lines_type CHECK (line_type IN
        ('charge', 'discount', 'adjustment_increase', 'adjustment_decrease')),
    CONSTRAINT ck_invoice_lines_description_len CHECK (length(btrim(description)) BETWEEN 1 AND 200),
    -- Req 8.10: every line is >= 0 paisa (deductions are expressed by line_type, not sign).
    CONSTRAINT ck_invoice_lines_amount_non_negative CHECK (amount >= 0),
    CONSTRAINT ck_invoice_lines_calc_input_object CHECK (jsonb_typeof(calc_input) = 'object')
);

CREATE INDEX ix_invoice_lines_society_invoice ON invoice_lines (society_id, invoice_id);
CREATE INDEX ix_invoice_lines_society_rule_version ON invoice_lines (society_id, rule_version_id);

-- Append-only: an issued invoice's lines are never recalculated or removed (Req 8.7, BR12).
CREATE OR REPLACE FUNCTION invoice_lines_block_mutation()
RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    RAISE EXCEPTION
        'invoice_lines is append-only: % is not permitted on a stored line (Req 8.7, BR12)',
        TG_OP
        USING ERRCODE = 'restrict_violation';
END;
$$;

COMMENT ON FUNCTION invoice_lines_block_mutation() IS
    'BEFORE UPDATE OR DELETE guard for invoice_lines: unconditionally raises so issued invoice '
    'lines are never recalculated or removed (Req 8.7, BR12). INSERT is not guarded.';

CREATE TRIGGER trg_invoice_lines_immutable
    BEFORE UPDATE OR DELETE ON invoice_lines
    FOR EACH ROW
    EXECUTE FUNCTION invoice_lines_block_mutation();

-- Row-Level Security (V5 convention, mandatory for every tenant-owned table).
ALTER TABLE invoices ENABLE ROW LEVEL SECURITY;
ALTER TABLE invoices FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON invoices
    USING      (society_id = current_setting('app.current_society', true)::uuid)
    WITH CHECK (society_id = current_setting('app.current_society', true)::uuid);

ALTER TABLE invoice_lines ENABLE ROW LEVEL SECURITY;
ALTER TABLE invoice_lines FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON invoice_lines
    USING      (society_id = current_setting('app.current_society', true)::uuid)
    WITH CHECK (society_id = current_setting('app.current_society', true)::uuid);
