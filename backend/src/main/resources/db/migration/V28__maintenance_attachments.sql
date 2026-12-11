-- =============================================================================
-- V28__maintenance_attachments.sql - files attached to maintenance requests
-- (task 42.1; Req 1.11, 1.12, 10)
-- =============================================================================
--
-- One row per file attached to a maintenance request. file_id references a row of the
-- filestorage module's "files" table by value only (no foreign key across modules); the
-- application verifies through FileService that the file belongs to the same Society and was
-- uploaded by the caller (or the caller is a Society_Admin).
--
-- Integrity rules enforced in the database:
--   * (society_id, request_id) references a request of the SAME society via
--     maintenance_requests(society_id, id) -- see the unique index added below.
--   * a file can be attached to a given request only once.
-- The per-request maximum (5) is enforced by the service.
--
-- TENANT-OWNED, V5 convention: NOT NULL society_id FK, ENABLE + FORCE RLS, tenant_isolation
-- policy. Runtime-role DML grants come from ALTER DEFAULT PRIVILEGES (infra/db-init).
-- =============================================================================

ALTER TABLE maintenance_requests
    ADD CONSTRAINT uq_maintenance_requests_society_id UNIQUE (society_id, id);

CREATE TABLE maintenance_attachments (
    id          UUID         NOT NULL DEFAULT uuid_generate_v7(),
    society_id  UUID         NOT NULL,
    request_id  UUID         NOT NULL,
    file_id     UUID         NOT NULL,
    added_by    UUID         NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT pk_maintenance_attachments PRIMARY KEY (id),
    CONSTRAINT fk_maintenance_attachments_society FOREIGN KEY (society_id) REFERENCES societies(id),
    CONSTRAINT fk_maintenance_attachments_request_same_society
        FOREIGN KEY (society_id, request_id) REFERENCES maintenance_requests (society_id, id)
        ON DELETE CASCADE,
    CONSTRAINT fk_maintenance_attachments_added_by FOREIGN KEY (added_by) REFERENCES users(id),
    CONSTRAINT uq_maintenance_attachments_request_file UNIQUE (request_id, file_id)
);

-- Tenant-first lookups (design IX): attachments of one request.
CREATE INDEX ix_maintenance_attachments_society_request
    ON maintenance_attachments (society_id, request_id);

-- Row-Level Security (V5 convention, mandatory for every tenant-owned table).
ALTER TABLE maintenance_attachments ENABLE ROW LEVEL SECURITY;
ALTER TABLE maintenance_attachments FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON maintenance_attachments
    USING      (society_id = current_setting('app.current_society', true)::uuid)
    WITH CHECK (society_id = current_setting('app.current_society', true)::uuid);
