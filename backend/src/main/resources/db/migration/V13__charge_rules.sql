-- =============================================================================
-- V13__charge_rules.sql - versioned, effective-dated charge rules
-- (task 22.1; Req 8.1-8.4, RD5, BR11)
-- =============================================================================
--
-- charge_rules          - one row per named rule of a Society (name, active flag). Mutable only in
--                         its name/active flag; the money-bearing terms live in versions.
-- charge_rule_versions  - the terms of a rule in effect from `effective_from`. A change to a rule
--                         ADDS a version; versions are APPEND-ONLY (Req 8.4, BR11). A billing run
--                         selects the version whose effective_from is the latest on/before the
--                         period date, and snapshots it onto the invoice (task 23.x).
--
-- Money (RD5, RD6, Req 8.2, 8.9): NUMERIC(19,2), never floating point. The service rejects any
-- amount with more than two decimals (not expressible in whole paisa) instead of rounding, so the
-- column scale is never relied on to silently coerce a value.
--
-- Authorized discounts/adjustments (Req 8.3, RD5; design "Per rule type"): configured on the
-- version by an actor holding CHARGE_RULE_CONFIGURE and audited. The charge engine (task 23.2)
-- applies them to the computed charge as explicit lines.
--   * discount_type/discount_value: 'percent' (0 < v <= 100) or 'fixed' (> 0, whole paisa).
--   * adjustment_amount: signed, non-zero, whole paisa (positive = surcharge, negative = credit).
--   * adjustment_reason: mandatory whenever a discount or adjustment is present, never otherwise.
--
-- Integrity:
--   * (society_id, charge_rule_id) references a rule of the SAME society (composite FK onto
--     uq_charge_rules_society_id). Rules with versions cannot be deleted (RESTRICT); deactivate.
--   * At most one version per (rule, effective_from): a second change on the same date is a
--     conflict, never an overwrite.
--   * trg_charge_rule_versions_immutable blocks every UPDATE/DELETE (same pattern as V3 audit).
--
-- TENANT-OWNED, V5 convention: NOT NULL society_id FK, ENABLE + FORCE RLS, tenant_isolation
-- policy. Runtime-role DML grants come from ALTER DEFAULT PRIVILEGES (infra/db-init).
-- =============================================================================

CREATE TABLE charge_rules (
    id         UUID         NOT NULL DEFAULT uuid_generate_v7(),
    society_id UUID         NOT NULL,
    name       TEXT         NOT NULL,
    active     BOOLEAN      NOT NULL DEFAULT true,
    created_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT pk_charge_rules PRIMARY KEY (id),
    CONSTRAINT fk_charge_rules_society FOREIGN KEY (society_id) REFERENCES societies(id),
    -- Target for the charge_rule_versions composite FK (same-society guarantee).
    CONSTRAINT uq_charge_rules_society_id UNIQUE (society_id, id),
    CONSTRAINT ck_charge_rules_name_len CHECK (length(btrim(name)) BETWEEN 1 AND 100)
);

CREATE UNIQUE INDEX ux_charge_rules_society_name ON charge_rules (society_id, lower(name));
CREATE INDEX ix_charge_rules_society_active ON charge_rules (society_id, active);

CREATE TRIGGER trg_charge_rules_set_updated_at
    BEFORE UPDATE ON charge_rules FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TABLE charge_rule_versions (
    id                 UUID           NOT NULL DEFAULT uuid_generate_v7(),
    society_id         UUID           NOT NULL,
    charge_rule_id     UUID           NOT NULL,
    computation_type   TEXT           NOT NULL,
    amount             NUMERIC(19,2)  NOT NULL,
    params             JSONB          NOT NULL DEFAULT '{}'::jsonb,
    effective_from     DATE           NOT NULL,
    discount_type      TEXT           NULL,
    discount_value     NUMERIC(19,2)  NULL,
    adjustment_amount  NUMERIC(19,2)  NULL,
    adjustment_reason  TEXT           NULL,
    created_by_user_id UUID           NULL,
    created_at         TIMESTAMPTZ    NOT NULL DEFAULT now(),

    CONSTRAINT pk_charge_rule_versions PRIMARY KEY (id),
    CONSTRAINT fk_charge_rule_versions_society FOREIGN KEY (society_id) REFERENCES societies(id),
    CONSTRAINT fk_charge_rule_versions_rule_same_society
        FOREIGN KEY (society_id, charge_rule_id) REFERENCES charge_rules (society_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_charge_rule_versions_created_by FOREIGN KEY (created_by_user_id) REFERENCES users(id),
    CONSTRAINT uq_charge_rule_versions_society_id UNIQUE (society_id, id),
    -- One version per rule per effective date: changes add versions, never overwrite (Req 8.4).
    CONSTRAINT uq_charge_rule_versions_rule_effective UNIQUE (charge_rule_id, effective_from),
    CONSTRAINT ck_charge_rule_versions_type CHECK (computation_type IN
        ('equal_per_unit', 'area_based', 'fixed_per_unit', 'recurring', 'one_time')),
    -- Req 8.2: strictly positive amount.
    CONSTRAINT ck_charge_rule_versions_amount_positive CHECK (amount > 0),
    CONSTRAINT ck_charge_rule_versions_params_object CHECK (jsonb_typeof(params) = 'object'),
    CONSTRAINT ck_charge_rule_versions_discount_pair
        CHECK ((discount_type IS NULL) = (discount_value IS NULL)),
    CONSTRAINT ck_charge_rule_versions_discount_type
        CHECK (discount_type IS NULL OR discount_type IN ('percent', 'fixed')),
    CONSTRAINT ck_charge_rule_versions_discount_value CHECK (discount_value IS NULL OR discount_value > 0),
    CONSTRAINT ck_charge_rule_versions_discount_percent
        CHECK (discount_type IS DISTINCT FROM 'percent' OR discount_value <= 100),
    CONSTRAINT ck_charge_rule_versions_adjustment_nonzero
        CHECK (adjustment_amount IS NULL OR adjustment_amount <> 0),
    -- Discounts/adjustments are explicit and justified; a reason exists iff one is configured.
    CONSTRAINT ck_charge_rule_versions_adjustment_reason CHECK (
        CASE WHEN discount_type IS NULL AND adjustment_amount IS NULL
             THEN adjustment_reason IS NULL
             ELSE adjustment_reason IS NOT NULL AND length(btrim(adjustment_reason)) BETWEEN 1 AND 500
        END)
);

-- Tenant-first lookup "version of rule R in effect on date D" (design IX).
CREATE INDEX ix_charge_rule_versions_society_rule_effective
    ON charge_rule_versions (society_id, charge_rule_id, effective_from);

-- Append-only: prior versions are retained, never overwritten or removed (Req 8.4, BR11).
CREATE OR REPLACE FUNCTION charge_rule_versions_block_mutation()
RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    RAISE EXCEPTION
        'charge_rule_versions is append-only: % is not permitted on a stored version (Req 8.4, BR11)',
        TG_OP
        USING ERRCODE = 'restrict_violation';
END;
$$;

COMMENT ON FUNCTION charge_rule_versions_block_mutation() IS
    'BEFORE UPDATE OR DELETE guard for charge_rule_versions: unconditionally raises so prior '
    'versions are retained and never overwritten (Req 8.4, BR11). INSERT is not guarded.';

CREATE TRIGGER trg_charge_rule_versions_immutable
    BEFORE UPDATE OR DELETE ON charge_rule_versions
    FOR EACH ROW
    EXECUTE FUNCTION charge_rule_versions_block_mutation();

-- Row-Level Security (V5 convention, mandatory for every tenant-owned table).
ALTER TABLE charge_rules ENABLE ROW LEVEL SECURITY;
ALTER TABLE charge_rules FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON charge_rules
    USING      (society_id = current_setting('app.current_society', true)::uuid)
    WITH CHECK (society_id = current_setting('app.current_society', true)::uuid);

ALTER TABLE charge_rule_versions ENABLE ROW LEVEL SECURITY;
ALTER TABLE charge_rule_versions FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON charge_rule_versions
    USING      (society_id = current_setting('app.current_society', true)::uuid)
    WITH CHECK (society_id = current_setting('app.current_society', true)::uuid);
