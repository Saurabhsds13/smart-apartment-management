-- =============================================================================
-- V22__payment_ledger.sql - append-only auditable ledger of every money movement
-- (task 25.3; Req 9.7, 9.8, 9.10, BR4, BR12, RD2)
-- =============================================================================
--
-- payment_ledger - ONE append-only row per financial event of a flat (design.md
--                  "payment_ledger"). Written in the SAME transaction as the event it journals,
--                  alongside the event's own audit record (Req 9.7, 9.10). Rows are NEVER updated
--                  or deleted: refunds and adjustments arrive as NEW rows, issued invoices are
--                  never rewritten (Req 9.8, BR12). The ledger is the chronological statement of a
--                  flat; a running credit/outstanding position is derived from it, never stored.
--
-- entry_type (design: payment / credit_created / allocation / adjustment / refund). The two
--   allocation kinds are distinguished because one spends a receipt and the other spends credit:
--     * payment            - a receipt's cash was received for the flat (ref_id = receipts.id).
--     * credit_created      - overpayment excess became unallocated account credit
--                             (ref_id = credit_entries.id; invoice_id NULL).
--     * receipt_allocation  - part of a receipt reduced one invoice's outstanding
--                             (ref_id = receipt_allocations.id; invoice_id set).
--     * credit_allocation   - unallocated credit reduced one invoice's outstanding
--                             (ref_id = credit_allocations.id; invoice_id set).
--     * adjustment          - an authorized, explicit change to a flat's dues/credit
--                             (invoice_id set when it waives/corrects a specific invoice's
--                             outstanding; NULL for a flat-level credit correction). NEVER rewrites
--                             the invoice's billed total or lines (Req 9.8, BR12); it is a separate
--                             signed ledger movement the outstanding calculation subtracts.
--     * refund              - unallocated account credit returned to the payer
--                             (ref_id = account_credits.id; invoice_id NULL).
--
-- SIGN CONVENTION (documented, Req 9.7):
--   `amount` is SIGNED from the flat's settlement perspective - a POSITIVE amount settles dues or
--   adds money/credit for the flat; a NEGATIVE amount returns or removes it.
--     payment            > 0  (cash received for the flat)
--     credit_created     > 0  (unallocated credit added)
--     receipt_allocation > 0  (invoice outstanding reduced by a receipt)
--     credit_allocation  > 0  (invoice outstanding reduced by credit)
--     adjustment         <> 0 (POSITIVE waives/reduces an invoice's outstanding or adds credit;
--                              NEGATIVE corrects/increases outstanding or removes credit)
--     refund             < 0  (unallocated credit returned to the payer; never silently discarded)
--   The service - not a CHECK - enforces that an adjustment never drives an invoice below zero or
--   above its billed total's remaining, and that a refund never drives the credit balance below
--   zero (cross-row rules held under the invoice/credit row locks). `reason` is REQUIRED for
--   adjustment and refund (the human justification of a non-cash movement) and is NULL otherwise.
--
-- Money (Req 9.2, 9.3, RD6): NUMERIC(19,2), never floating point; `amount` is a whole number of
-- paisa (the service rejects sub-paisa) and is never zero.
--
-- Integrity:
--   * Composite same-society FKs: (society_id, flat_id) -> flats, (society_id, invoice_id) ->
--     invoices (nullable). ref_id points at the source row of several tables, so it is not a FK;
--     the originating row's own table carries the referential guarantee.
--   * Appends only: the shared payments_block_mutation() guard (V20) rejects every UPDATE/DELETE.
--   * entry_type is constrained to the six kinds; reason presence matches the kind.
--
-- TENANT-OWNED, V5 convention: NOT NULL society_id FK, tenant-first indexes, ENABLE + FORCE RLS,
-- tenant_isolation policy. Runtime-role DML grants come from ALTER DEFAULT PRIVILEGES.
-- =============================================================================
CREATE TABLE payment_ledger (
    id               UUID           NOT NULL DEFAULT uuid_generate_v7(),
    -- A gap-free, strictly increasing insertion order. created_at alone cannot order entries written
    -- in the same transaction (they share a timestamp) and a UUIDv7 is only ms-ordered, so the
    -- chronological statement orders by (created_at, seq) with seq breaking same-instant ties.
    seq              BIGINT         GENERATED ALWAYS AS IDENTITY,
    society_id       UUID           NOT NULL,
    flat_id          UUID           NOT NULL,
    entry_type       TEXT           NOT NULL,
    amount           NUMERIC(19,2)  NOT NULL,
    ref_id           UUID           NULL,
    invoice_id       UUID           NULL,
    reason           TEXT           NULL,
    created_by_user_id UUID         NOT NULL,
    created_at       TIMESTAMPTZ    NOT NULL DEFAULT now(),
    CONSTRAINT pk_payment_ledger PRIMARY KEY (id),
    CONSTRAINT fk_payment_ledger_society FOREIGN KEY (society_id) REFERENCES societies(id),
    CONSTRAINT fk_payment_ledger_flat_same_society
        FOREIGN KEY (society_id, flat_id) REFERENCES flats (society_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_payment_ledger_invoice_same_society
        FOREIGN KEY (society_id, invoice_id) REFERENCES invoices (society_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_payment_ledger_created_by FOREIGN KEY (created_by_user_id) REFERENCES users(id),
    CONSTRAINT ck_payment_ledger_entry_type CHECK (entry_type IN
        ('payment', 'credit_created', 'receipt_allocation', 'credit_allocation', 'adjustment', 'refund')),
    -- Req 9.2: a ledger movement is a non-zero whole-paisa amount (sign per the convention above).
    CONSTRAINT ck_payment_ledger_amount_nonzero CHECK (amount <> 0),
    -- reason is the human justification required for the explicit non-cash movements (Req 9.8).
    CONSTRAINT ck_payment_ledger_reason CHECK (
        (entry_type IN ('adjustment', 'refund') AND reason IS NOT NULL AND length(btrim(reason)) BETWEEN 1 AND 500)
        OR (entry_type NOT IN ('adjustment', 'refund') AND reason IS NULL)),
    -- a refund/credit_created/credit_level adjustment is flat-level (no invoice); allocations/
    -- payments/invoice adjustments may carry an invoice. A refund never targets an invoice.
    CONSTRAINT ck_payment_ledger_refund_no_invoice CHECK (entry_type <> 'refund' OR invoice_id IS NULL)
);
-- Tenant-first chronological statement of a flat (the GET /payment-ledger read); and a by-invoice
-- lookup for the outstanding/paid derivation that counts adjustment movements per invoice.
CREATE INDEX ix_payment_ledger_society_flat_seq ON payment_ledger (society_id, flat_id, seq);
CREATE INDEX ix_payment_ledger_society_invoice ON payment_ledger (society_id, invoice_id);

-- Append-only guard (reuse payments_block_mutation() from V20): a journalled movement is never
-- rewritten or removed; corrections are new rows (Req 9.7, 9.8).
CREATE TRIGGER trg_payment_ledger_immutable
    BEFORE UPDATE OR DELETE ON payment_ledger FOR EACH ROW EXECUTE FUNCTION payments_block_mutation();

-- Row-Level Security (V5 convention, mandatory for every tenant-owned table).
ALTER TABLE payment_ledger ENABLE ROW LEVEL SECURITY;
ALTER TABLE payment_ledger FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON payment_ledger
    USING      (society_id = current_setting('app.current_society', true)::uuid)
    WITH CHECK (society_id = current_setting('app.current_society', true)::uuid);
