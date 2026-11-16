-- =============================================================================
-- V17__visitor_records.sql - visitor entry/exit log and approval decision columns
-- (task 27.1; Req 10.1-10.7, 11.2, Edge-VisitorExitWithoutEntry)
-- =============================================================================
--
-- One row per visit to a Society's premises. A row is created only by recording an ENTRY
-- (status inside, Req 10.1); an EXIT updates that same row (status exited, Req 10.4). There is
-- no way to insert an exited row without its entry, so an exit without a matching open entry
-- can never produce an orphan record (Req 10.5, Edge-VisitorExitWithoutEntry): the service
-- rejects it and the CHECKs below make an exit-only row unrepresentable.
--
-- The decision columns (approved / denied, Req 11.2-11.3) are filled by the approval workflow
-- (task 27.2); a recorded decision is final (enforced by the service).
--
-- Integrity rules enforced in the database (not only in the service):
--   * (society_id, flat_id) references a flat of the SAME society via flats(society_id, id)
--     (uq_flats_society_id, V10). A flat with visitor records cannot be deleted (RESTRICT).
--   * visitor_name is trimmed and 1-100 characters; contact, when present, trimmed 1-20 (Req 10.1).
--   * status is inside / exited; exit_at and the exit actor are set iff status = 'exited', and
--     exit_at is never before entry_at (Req 10.4).
--   * decision is approved / denied or NULL; decision_at and the deciding user are set iff a
--     decision is recorded, never before entry_at (Req 11.2).
--   * version supports optimistic locking of concurrent updates (design "Optimistic locking").
--
-- TENANT-OWNED, V5 convention: NOT NULL society_id FK, ENABLE + FORCE RLS, tenant_isolation
-- policy. Runtime-role DML grants come from ALTER DEFAULT PRIVILEGES (infra/db-init).
-- =============================================================================

CREATE TABLE visitor_records (
    id                         UUID         NOT NULL DEFAULT uuid_generate_v7(),
    society_id                 UUID         NOT NULL,
    flat_id                    UUID         NULL,
    visitor_name               TEXT         NOT NULL,
    contact                    TEXT         NULL,
    status                     TEXT         NOT NULL DEFAULT 'inside',
    entry_at                   TIMESTAMPTZ  NOT NULL,
    entry_recorded_by_user_id  UUID         NOT NULL,
    exit_at                    TIMESTAMPTZ  NULL,
    exit_recorded_by_user_id   UUID         NULL,
    decision                   TEXT         NULL,
    decision_at                TIMESTAMPTZ  NULL,
    decided_by_user_id         UUID         NULL,
    version                    BIGINT       NOT NULL DEFAULT 0,
    created_at                 TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at                 TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT pk_visitor_records PRIMARY KEY (id),
    CONSTRAINT fk_visitor_records_society FOREIGN KEY (society_id) REFERENCES societies(id),
    CONSTRAINT fk_visitor_records_flat_same_society
        FOREIGN KEY (society_id, flat_id) REFERENCES flats (society_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_visitor_records_entry_recorded_by
        FOREIGN KEY (entry_recorded_by_user_id) REFERENCES users(id),
    CONSTRAINT fk_visitor_records_exit_recorded_by
        FOREIGN KEY (exit_recorded_by_user_id) REFERENCES users(id),
    CONSTRAINT fk_visitor_records_decided_by
        FOREIGN KEY (decided_by_user_id) REFERENCES users(id),
    -- Req 10.1: name trimmed, 1-100 characters; contact optional, trimmed, at most 20.
    CONSTRAINT ck_visitor_records_name
        CHECK (visitor_name = btrim(visitor_name) AND length(visitor_name) BETWEEN 1 AND 100),
    CONSTRAINT ck_visitor_records_contact
        CHECK (contact IS NULL OR (contact = btrim(contact) AND length(contact) BETWEEN 1 AND 20)),
    CONSTRAINT ck_visitor_records_status
        CHECK (status IN ('inside', 'exited')),
    -- Req 10.4: the exit (time and actor) is recorded exactly when the visitor has exited.
    CONSTRAINT ck_visitor_records_exit
        CHECK ((status = 'exited') = (exit_at IS NOT NULL)
           AND (exit_at IS NULL) = (exit_recorded_by_user_id IS NULL)),
    CONSTRAINT ck_visitor_records_exit_after_entry
        CHECK (exit_at IS NULL OR exit_at >= entry_at),
    -- Req 11.2: a decision carries its server-recorded time and deciding user.
    CONSTRAINT ck_visitor_records_decision
        CHECK (decision IS NULL OR decision IN ('approved', 'denied')),
    CONSTRAINT ck_visitor_records_decision_at
        CHECK ((decision IS NULL) = (decision_at IS NULL)
           AND (decision IS NULL) = (decided_by_user_id IS NULL)),
    CONSTRAINT ck_visitor_records_decision_after_entry
        CHECK (decision_at IS NULL OR decision_at >= entry_at),
    CONSTRAINT ck_visitor_records_version CHECK (version >= 0)
);

-- Tenant-first lookups (design IX): who is inside, newest-first log, per-flat log.
CREATE INDEX ix_visitor_records_society_status
    ON visitor_records (society_id, status);
CREATE INDEX ix_visitor_records_society_entry_at
    ON visitor_records (society_id, entry_at DESC);
CREATE INDEX ix_visitor_records_society_flat
    ON visitor_records (society_id, flat_id)
    WHERE flat_id IS NOT NULL;

CREATE TRIGGER trg_visitor_records_set_updated_at
    BEFORE UPDATE ON visitor_records FOR EACH ROW EXECUTE FUNCTION set_updated_at();

-- Row-Level Security (V5 convention, mandatory for every tenant-owned table).
ALTER TABLE visitor_records ENABLE ROW LEVEL SECURITY;
ALTER TABLE visitor_records FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON visitor_records
    USING      (society_id = current_setting('app.current_society', true)::uuid)
    WITH CHECK (society_id = current_setting('app.current_society', true)::uuid);
