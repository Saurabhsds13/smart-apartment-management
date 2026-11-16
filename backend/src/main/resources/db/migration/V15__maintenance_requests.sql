-- =============================================================================
-- V15__maintenance_requests.sql - maintenance request lifecycle
-- (task 20.1; Req 7.1-7.7)
-- =============================================================================
--
-- One row per maintenance request raised by a member of a Society, either about a flat
-- (flat_id set) or about a common area (flat_id NULL, Req 7.1).
--
-- Lifecycle (enforced by the service; the CHECKs below are the storage-level backstop):
--   open --assign--> assigned --start--> in_progress --resolve--> resolved
--   An admin/facility manager may re-assign while the request is assigned or in_progress; the
--   status becomes assigned again (Req 7.3). A resolved request is final.
--
-- Integrity rules enforced in the database (not only in the service):
--   * (society_id, flat_id) references a flat of the SAME society via flats(society_id, id)
--     (uq_flats_society_id, V10). A flat with requests cannot be deleted (RESTRICT).
--   * description is non-blank and at most 2000 characters (Req 7.2).
--   * status is one of open / assigned / in_progress / resolved.
--   * An assignee exists exactly when the request has left the open state.
--   * resolved_at is set if and only if status = 'resolved' (Req 7.6).
--   * version supports optimistic locking of concurrent updates (design "Optimistic locking").
--
-- TENANT-OWNED, V5 convention: NOT NULL society_id FK, ENABLE + FORCE RLS, tenant_isolation
-- policy. Runtime-role DML grants come from ALTER DEFAULT PRIVILEGES (infra/db-init).
-- =============================================================================

CREATE TABLE maintenance_requests (
    id                   UUID         NOT NULL DEFAULT uuid_generate_v7(),
    society_id           UUID         NOT NULL,
    flat_id              UUID         NULL,
    requested_by_user_id UUID         NOT NULL,
    description          TEXT         NOT NULL,
    status               TEXT         NOT NULL DEFAULT 'open',
    assignee_user_id     UUID         NULL,
    status_updated_at    TIMESTAMPTZ  NOT NULL DEFAULT now(),
    resolved_at          TIMESTAMPTZ  NULL,
    version              BIGINT       NOT NULL DEFAULT 0,
    created_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT pk_maintenance_requests PRIMARY KEY (id),
    CONSTRAINT fk_maintenance_requests_society FOREIGN KEY (society_id) REFERENCES societies(id),
    CONSTRAINT fk_maintenance_requests_flat_same_society
        FOREIGN KEY (society_id, flat_id) REFERENCES flats (society_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_maintenance_requests_requested_by FOREIGN KEY (requested_by_user_id) REFERENCES users(id),
    CONSTRAINT fk_maintenance_requests_assignee FOREIGN KEY (assignee_user_id) REFERENCES users(id),
    CONSTRAINT ck_maintenance_requests_status
        CHECK (status IN ('open', 'assigned', 'in_progress', 'resolved')),
    -- Req 7.2: non-empty, at most 2000 characters.
    CONSTRAINT ck_maintenance_requests_description_len
        CHECK (length(btrim(description)) BETWEEN 1 AND 2000),
    -- Open requests have no assignee; every later state has one (Req 7.3).
    CONSTRAINT ck_maintenance_requests_assignee
        CHECK ((status = 'open') = (assignee_user_id IS NULL)),
    -- Req 7.6: the resolution time is recorded exactly when the request is resolved.
    CONSTRAINT ck_maintenance_requests_resolved_at
        CHECK ((status = 'resolved') = (resolved_at IS NOT NULL)),
    CONSTRAINT ck_maintenance_requests_resolved_after_created
        CHECK (resolved_at IS NULL OR resolved_at >= created_at),
    CONSTRAINT ck_maintenance_requests_version CHECK (version >= 0)
);

-- Tenant-first lookups (design IX): status board, "my requests", "assigned to me".
CREATE INDEX ix_maintenance_requests_society_status
    ON maintenance_requests (society_id, status);
CREATE INDEX ix_maintenance_requests_society_requested_by
    ON maintenance_requests (society_id, requested_by_user_id);
CREATE INDEX ix_maintenance_requests_society_assignee
    ON maintenance_requests (society_id, assignee_user_id)
    WHERE assignee_user_id IS NOT NULL;
CREATE INDEX ix_maintenance_requests_society_flat
    ON maintenance_requests (society_id, flat_id)
    WHERE flat_id IS NOT NULL;

CREATE TRIGGER trg_maintenance_requests_set_updated_at
    BEFORE UPDATE ON maintenance_requests FOR EACH ROW EXECUTE FUNCTION set_updated_at();

-- Row-Level Security (V5 convention, mandatory for every tenant-owned table).
ALTER TABLE maintenance_requests ENABLE ROW LEVEL SECURITY;
ALTER TABLE maintenance_requests FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON maintenance_requests
    USING      (society_id = current_setting('app.current_society', true)::uuid)
    WITH CHECK (society_id = current_setting('app.current_society', true)::uuid);
