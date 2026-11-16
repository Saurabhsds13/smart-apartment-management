-- =============================================================================
-- V20__payments.sql - manually recorded receipts, their payments and invoice allocations
-- (task 25.1; Req 9.1-9.4, 9.9, BR3, BR4, BR7, RD6)
-- =============================================================================
--
-- receipts            - one row per recorded payment event of a flat: the payment reference
--                       (`external_reference`, unique per Society, case-insensitively), the amount
--                       and the date the money was received. Append-only (Req 9.8: nothing is
--                       rewritten; refunds/adjustments arrive as ledger entries in task 25.2).
-- payments            - the money received for a receipt (design: RECEIPTS ||--o{ PAYMENTS). Every
--                       MVP payment is a MANUAL entry made by an authorized user: `verification` is
--                       constrained to 'manual' and no gateway/transaction/bank-verification column
--                       exists, so a row can never claim to be gateway- or bank-verified (Req 9.4,
--                       BR7). `method` only records HOW the payer handed the money over.
-- receipt_allocations - how a receipt reduces specific invoices' balances (Req 9.1). The part of a
--                       receipt not allocated (overpayment, Req 9.5, BR4) is
--                       `receipts.amount - sum(allocations)`; task 25.2 turns it into account credit.
--
-- Money (Req 9.2, 9.3, RD6): NUMERIC(19,2), never floating point; receipt, payment and allocation
-- amounts are strictly positive. The service rejects sub-paisa values instead of rounding.
--
-- Integrity:
--   * Composite same-society FKs: (society_id, flat_id) -> flats, (society_id, receipt_id) ->
--     receipts, (society_id, invoice_id) -> invoices. All RESTRICT: paid invoices/receipts cannot
--     be deleted.
--   * Duplicate prevention (Req 9.9, BR3): UNIQUE (society_id, lower(external_reference)) is the
--     storage backstop of the service's pre-check. The reference is stored trimmed.
--   * One payment per receipt in the MVP (UNIQUE (receipt_id)); the receipt/payment split mirrors
--     the design and leaves room for split tenders later.
--   * receipts, payments and receipt_allocations are append-only (same pattern as V13/V16): any
--     UPDATE or DELETE is rejected. An invoice's status progress lives on `invoices` (V16 allows it).
--   * An allocation never exceeds the invoice outstanding (Req 9.5, BR4) - enforced by the service
--     under row locks on the invoices (a cross-row rule that a CHECK cannot express).
--
-- TENANT-OWNED, V5 convention: NOT NULL society_id FK, tenant-first indexes, ENABLE + FORCE RLS,
-- tenant_isolation policy. Runtime-role DML grants come from ALTER DEFAULT PRIVILEGES.
-- =============================================================================
CREATE TABLE receipts (
    id                  UUID           NOT NULL DEFAULT uuid_generate_v7(),
    society_id          UUID           NOT NULL,
    flat_id             UUID           NOT NULL,
    external_reference  TEXT           NOT NULL,
    amount              NUMERIC(19,2)  NOT NULL,
    received_on         DATE           NOT NULL,
    notes               TEXT           NULL,
    recorded_by_user_id UUID           NOT NULL,
    created_at          TIMESTAMPTZ    NOT NULL DEFAULT now(),
    CONSTRAINT pk_receipts PRIMARY KEY (id),
    CONSTRAINT fk_receipts_society FOREIGN KEY (society_id) REFERENCES societies(id),
    CONSTRAINT fk_receipts_flat_same_society
        FOREIGN KEY (society_id, flat_id) REFERENCES flats (society_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_receipts_recorded_by FOREIGN KEY (recorded_by_user_id) REFERENCES users(id),
    -- Target for composite FKs (same-society guarantee).
    CONSTRAINT uq_receipts_society_id UNIQUE (society_id, id),
    CONSTRAINT ck_receipts_reference_trimmed
        CHECK (external_reference = btrim(external_reference) AND length(external_reference) BETWEEN 1 AND 100),
    -- Req 9.2: strictly positive amount.
    CONSTRAINT ck_receipts_amount_positive CHECK (amount > 0),
    CONSTRAINT ck_receipts_notes_len CHECK (notes IS NULL OR length(btrim(notes)) BETWEEN 1 AND 500)
);
-- Req 9.9, BR3: one receipt per external reference per Society (case-insensitive).
CREATE UNIQUE INDEX ux_receipts_society_reference ON receipts (society_id, lower(external_reference));
-- Tenant-first lookups (design IX): a flat's receipts, newest first; date-range listing.
CREATE INDEX ix_receipts_society_flat ON receipts (society_id, flat_id, received_on DESC);
CREATE INDEX ix_receipts_society_received_on ON receipts (society_id, received_on DESC);

CREATE TABLE payments (
    id           UUID           NOT NULL DEFAULT uuid_generate_v7(),
    society_id   UUID           NOT NULL,
    receipt_id   UUID           NOT NULL,
    amount       NUMERIC(19,2)  NOT NULL,
    method       TEXT           NOT NULL,
    -- Req 9.4, BR7: only manual recording exists; never bank/gateway verified.
    verification TEXT           NOT NULL DEFAULT 'manual',
    created_at   TIMESTAMPTZ    NOT NULL DEFAULT now(),
    CONSTRAINT pk_payments PRIMARY KEY (id),
    CONSTRAINT fk_payments_society FOREIGN KEY (society_id) REFERENCES societies(id),
    CONSTRAINT fk_payments_receipt_same_society
        FOREIGN KEY (society_id, receipt_id) REFERENCES receipts (society_id, id) ON DELETE RESTRICT,
    CONSTRAINT uq_payments_receipt UNIQUE (receipt_id),
    CONSTRAINT ck_payments_amount_positive CHECK (amount > 0),
    CONSTRAINT ck_payments_method CHECK (method IN ('cash', 'cheque', 'bank_transfer', 'upi', 'other')),
    CONSTRAINT ck_payments_verification_manual CHECK (verification = 'manual')
);
CREATE INDEX ix_payments_society_receipt ON payments (society_id, receipt_id);

CREATE TABLE receipt_allocations (
    id         UUID           NOT NULL DEFAULT uuid_generate_v7(),
    society_id UUID           NOT NULL,
    receipt_id UUID           NOT NULL,
    invoice_id UUID           NOT NULL,
    amount     NUMERIC(19,2)  NOT NULL,
    created_at TIMESTAMPTZ    NOT NULL DEFAULT now(),
    CONSTRAINT pk_receipt_allocations PRIMARY KEY (id),
    CONSTRAINT fk_receipt_allocations_society FOREIGN KEY (society_id) REFERENCES societies(id),
    CONSTRAINT fk_receipt_allocations_receipt_same_society
        FOREIGN KEY (society_id, receipt_id) REFERENCES receipts (society_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_receipt_allocations_invoice_same_society
        FOREIGN KEY (society_id, invoice_id) REFERENCES invoices (society_id, id) ON DELETE RESTRICT,
    -- A receipt allocates to an invoice at most once.
    CONSTRAINT uq_receipt_allocations_receipt_invoice UNIQUE (receipt_id, invoice_id),
    CONSTRAINT ck_receipt_allocations_amount_positive CHECK (amount > 0)
);
CREATE INDEX ix_receipt_allocations_society_receipt ON receipt_allocations (society_id, receipt_id);
CREATE INDEX ix_receipt_allocations_society_invoice ON receipt_allocations (society_id, invoice_id);

-- Append-only guard shared by the three tables (Req 9.8, 9.7: nothing is rewritten or removed).
CREATE OR REPLACE FUNCTION payments_block_mutation()
RETURNS trigger
LANGUAGE plpgsql
AS $$
BEGIN
    RAISE EXCEPTION
        '% is append-only: % is not permitted on a stored row (Req 9.7, 9.8)', TG_TABLE_NAME, TG_OP
        USING ERRCODE = 'restrict_violation';
END;
$$;
COMMENT ON FUNCTION payments_block_mutation() IS
    'BEFORE UPDATE OR DELETE guard for receipts, payments and receipt_allocations: unconditionally '
    'raises so recorded money movements are never rewritten or removed. INSERT is not guarded.';
CREATE TRIGGER trg_receipts_immutable
    BEFORE UPDATE OR DELETE ON receipts FOR EACH ROW EXECUTE FUNCTION payments_block_mutation();
CREATE TRIGGER trg_payments_immutable
    BEFORE UPDATE OR DELETE ON payments FOR EACH ROW EXECUTE FUNCTION payments_block_mutation();
CREATE TRIGGER trg_receipt_allocations_immutable
    BEFORE UPDATE OR DELETE ON receipt_allocations FOR EACH ROW EXECUTE FUNCTION payments_block_mutation();

-- Row-Level Security (V5 convention, mandatory for every tenant-owned table).
ALTER TABLE receipts ENABLE ROW LEVEL SECURITY;
ALTER TABLE receipts FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON receipts
    USING      (society_id = current_setting('app.current_society', true)::uuid)
    WITH CHECK (society_id = current_setting('app.current_society', true)::uuid);
ALTER TABLE payments ENABLE ROW LEVEL SECURITY;
ALTER TABLE payments FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON payments
    USING      (society_id = current_setting('app.current_society', true)::uuid)
    WITH CHECK (society_id = current_setting('app.current_society', true)::uuid);
ALTER TABLE receipt_allocations ENABLE ROW LEVEL SECURITY;
ALTER TABLE receipt_allocations FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON receipt_allocations
    USING      (society_id = current_setting('app.current_society', true)::uuid)
    WITH CHECK (society_id = current_setting('app.current_society', true)::uuid);
