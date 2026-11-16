-- =============================================================================
-- V21__account_credits.sql - unallocated account credit of a flat and its allocations
-- (task 25.2; Req 9.5, 9.6, 9.10, BR4, Edge-PartialPaymentMultipleInvoices, RD2)
-- =============================================================================
--
-- account_credits    - the single running unallocated credit balance of a flat (UNIQUE
--                       (society_id, flat_id)). An overpayment (receipt amount beyond the targeted
--                       invoices' outstanding, Req 9.5, BR4) adds to this balance; an authorized
--                       allocation (Req 9.6) subtracts from it. `balance` is the only mutable
--                       column and is >= 0 (CHECK); `version` gives optimistic locking of the two
--                       concurrent writers (overpayment while an allocation runs). Unlike the
--                       append-only money tables this row is UPDATEd by the service, so it carries
--                       created_at/updated_at and the shared set_updated_at() trigger, NOT the
--                       payments_block_mutation() guard.
--
-- credit_entries     - append-only provenance of every credit CREATION: links the created amount to
--                       its source receipt (source_receipt_id). The design's single
--                       account_credits.source_receipt_id cannot hold the many receipts that feed one
--                       accumulating balance, so provenance lives in this child table; the full
--                       cross-type payment_ledger arrives in task 25.3. Append-only.
--
-- credit_allocations - append-only record of applying credit to one invoice: reduces the credit
--                       balance and the invoice balance by the SAME `amount` (> 0) in one
--                       transaction (Req 9.6). `allocated_by_user_id` is the acting Accountant.
--
-- Money (Req 9.2, 9.3, RD6): NUMERIC(19,2), never floating point. balance >= 0 and every entry /
-- allocation amount is strictly positive.
--
-- Integrity:
--   * Composite same-society FKs: (society_id, flat_id) -> flats, (society_id, account_credit_id)
--     -> account_credits, (society_id, invoice_id) -> invoices, (society_id, receipt_id) ->
--     receipts. All RESTRICT.
--   * An allocation never drives the credit balance or an invoice below zero (Req 9.6, BR4) -
--     a cross-row rule the service enforces under the credit row lock and the invoice row locks
--     (InvoiceSettlementService); a CHECK alone cannot express it, but balance >= 0 is the backstop.
--   * credit_entries and credit_allocations are append-only (same payments_block_mutation() guard
--     as V20); account_credits is deliberately mutable (balance only, via the service).
--
-- TENANT-OWNED, V5 convention: NOT NULL society_id FK, tenant-first indexes, ENABLE + FORCE RLS,
-- tenant_isolation policy. Runtime-role DML grants come from ALTER DEFAULT PRIVILEGES.
-- =============================================================================
CREATE TABLE account_credits (
    id          UUID           NOT NULL DEFAULT uuid_generate_v7(),
    society_id  UUID           NOT NULL,
    flat_id     UUID           NOT NULL,
    balance     NUMERIC(19,2)  NOT NULL DEFAULT 0,
    version     BIGINT         NOT NULL DEFAULT 0,
    created_at  TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ    NOT NULL DEFAULT now(),
    CONSTRAINT pk_account_credits PRIMARY KEY (id),
    CONSTRAINT fk_account_credits_society FOREIGN KEY (society_id) REFERENCES societies(id),
    CONSTRAINT fk_account_credits_flat_same_society
        FOREIGN KEY (society_id, flat_id) REFERENCES flats (society_id, id) ON DELETE RESTRICT,
    -- One running credit balance per flat (Req 9.5: the flat's unallocated credit).
    CONSTRAINT uq_account_credits_society_flat UNIQUE (society_id, flat_id),
    -- Target for composite FKs (same-society guarantee).
    CONSTRAINT uq_account_credits_society_id UNIQUE (society_id, id),
    -- Req 9.5, 9.6, BR4: a credit balance never goes negative.
    CONSTRAINT ck_account_credits_balance_non_negative CHECK (balance >= 0),
    CONSTRAINT ck_account_credits_version CHECK (version >= 0)
);
-- Tenant-first lookup: a flat's credit balance.
CREATE INDEX ix_account_credits_society_flat ON account_credits (society_id, flat_id);

CREATE TRIGGER trg_account_credits_set_updated_at
    BEFORE UPDATE ON account_credits FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TABLE credit_entries (
    id                UUID           NOT NULL DEFAULT uuid_generate_v7(),
    society_id        UUID           NOT NULL,
    account_credit_id UUID           NOT NULL,
    source_receipt_id UUID           NOT NULL,
    amount            NUMERIC(19,2)  NOT NULL,
    created_by_user_id UUID          NOT NULL,
    created_at        TIMESTAMPTZ    NOT NULL DEFAULT now(),
    CONSTRAINT pk_credit_entries PRIMARY KEY (id),
    CONSTRAINT fk_credit_entries_society FOREIGN KEY (society_id) REFERENCES societies(id),
    CONSTRAINT fk_credit_entries_credit_same_society
        FOREIGN KEY (society_id, account_credit_id) REFERENCES account_credits (society_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_credit_entries_receipt_same_society
        FOREIGN KEY (society_id, source_receipt_id) REFERENCES receipts (society_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_credit_entries_created_by FOREIGN KEY (created_by_user_id) REFERENCES users(id),
    -- One credit entry per source receipt (a receipt contributes its excess once).
    CONSTRAINT uq_credit_entries_source_receipt UNIQUE (source_receipt_id),
    CONSTRAINT ck_credit_entries_amount_positive CHECK (amount > 0)
);
CREATE INDEX ix_credit_entries_society_credit ON credit_entries (society_id, account_credit_id);
CREATE INDEX ix_credit_entries_society_receipt ON credit_entries (society_id, source_receipt_id);

CREATE TABLE credit_allocations (
    id                 UUID           NOT NULL DEFAULT uuid_generate_v7(),
    society_id         UUID           NOT NULL,
    account_credit_id  UUID           NOT NULL,
    invoice_id         UUID           NOT NULL,
    amount             NUMERIC(19,2)  NOT NULL,
    allocated_by_user_id UUID         NOT NULL,
    created_at         TIMESTAMPTZ    NOT NULL DEFAULT now(),
    CONSTRAINT pk_credit_allocations PRIMARY KEY (id),
    CONSTRAINT fk_credit_allocations_society FOREIGN KEY (society_id) REFERENCES societies(id),
    CONSTRAINT fk_credit_allocations_credit_same_society
        FOREIGN KEY (society_id, account_credit_id) REFERENCES account_credits (society_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_credit_allocations_invoice_same_society
        FOREIGN KEY (society_id, invoice_id) REFERENCES invoices (society_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_credit_allocations_allocated_by FOREIGN KEY (allocated_by_user_id) REFERENCES users(id),
    CONSTRAINT ck_credit_allocations_amount_positive CHECK (amount > 0)
);
CREATE INDEX ix_credit_allocations_society_credit ON credit_allocations (society_id, account_credit_id);
CREATE INDEX ix_credit_allocations_society_invoice ON credit_allocations (society_id, invoice_id);

-- Append-only guards (reuse payments_block_mutation() from V20): credit creation and allocation
-- records are never rewritten or removed (Req 9.7, 9.8). account_credits is intentionally NOT
-- guarded - its balance is the one mutable figure, updated only by the service under row lock.
CREATE TRIGGER trg_credit_entries_immutable
    BEFORE UPDATE OR DELETE ON credit_entries FOR EACH ROW EXECUTE FUNCTION payments_block_mutation();
CREATE TRIGGER trg_credit_allocations_immutable
    BEFORE UPDATE OR DELETE ON credit_allocations FOR EACH ROW EXECUTE FUNCTION payments_block_mutation();

-- Row-Level Security (V5 convention, mandatory for every tenant-owned table).
ALTER TABLE account_credits ENABLE ROW LEVEL SECURITY;
ALTER TABLE account_credits FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON account_credits
    USING      (society_id = current_setting('app.current_society', true)::uuid)
    WITH CHECK (society_id = current_setting('app.current_society', true)::uuid);
ALTER TABLE credit_entries ENABLE ROW LEVEL SECURITY;
ALTER TABLE credit_entries FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON credit_entries
    USING      (society_id = current_setting('app.current_society', true)::uuid)
    WITH CHECK (society_id = current_setting('app.current_society', true)::uuid);
ALTER TABLE credit_allocations ENABLE ROW LEVEL SECURITY;
ALTER TABLE credit_allocations FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON credit_allocations
    USING      (society_id = current_setting('app.current_society', true)::uuid)
    WITH CHECK (society_id = current_setting('app.current_society', true)::uuid);
