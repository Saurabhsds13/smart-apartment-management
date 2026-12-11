-- =============================================================================
-- V24__files.sql - secure file metadata (task 34.2; Req 1.11, 1.12, 17.6, 17.7)
-- =============================================================================
--
-- One row per uploaded file. The BYTES are not stored here: they live in the file store outside
-- any web-executable path, addressed by storage_key, a server-generated relative key
-- ("<society_id>/<file_id>") that never contains client-supplied text. The client's file name is
-- kept only as display metadata (sanitized by the service).
--
-- status: 'temporary' for a new upload not yet attached to a domain record; 'attached' once a
-- owning module has claimed it. Only temporary files expire under the temp_upload retention
-- category (V23, 30 days), so attached files are never purged by it.
--
-- content_type is restricted to the same allow-list the service enforces and size_bytes is
-- bounded, so an out-of-policy row cannot exist even if the service were bypassed.
--
-- TENANT-OWNED, V5 convention: NOT NULL society_id FK, ENABLE + FORCE RLS, tenant_isolation
-- policy. Runtime-role DML grants come from ALTER DEFAULT PRIVILEGES (infra/db-init).
-- =============================================================================
CREATE TABLE files (
    id                  UUID         NOT NULL DEFAULT uuid_generate_v7(),
    society_id          UUID         NOT NULL,
    original_name       TEXT         NOT NULL,
    content_type        TEXT         NOT NULL,
    size_bytes          BIGINT       NOT NULL,
    storage_key         TEXT         NOT NULL,
    status              TEXT         NOT NULL DEFAULT 'temporary',
    uploaded_by_user_id UUID         NOT NULL,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT pk_files PRIMARY KEY (id),
    CONSTRAINT fk_files_society FOREIGN KEY (society_id) REFERENCES societies(id),
    CONSTRAINT fk_files_uploaded_by FOREIGN KEY (uploaded_by_user_id) REFERENCES users(id),
    CONSTRAINT uq_files_storage_key UNIQUE (storage_key),
    CONSTRAINT ck_files_name CHECK (length(original_name) BETWEEN 1 AND 255),
    CONSTRAINT ck_files_content_type
        CHECK (content_type IN ('image/jpeg', 'image/png', 'application/pdf')),
    CONSTRAINT ck_files_size CHECK (size_bytes > 0 AND size_bytes <= 10485760),
    CONSTRAINT ck_files_status CHECK (status IN ('temporary', 'attached'))
);

-- Tenant-first lookups (design IX); retention scans temporary files by age.
CREATE INDEX ix_files_society_status_created
    ON files (society_id, status, created_at);

CREATE TRIGGER trg_files_set_updated_at
    BEFORE UPDATE ON files FOR EACH ROW EXECUTE FUNCTION set_updated_at();

-- Row-Level Security (V5 convention, mandatory for every tenant-owned table).
ALTER TABLE files ENABLE ROW LEVEL SECURITY;
ALTER TABLE files FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON files
    USING      (society_id = current_setting('app.current_society', true)::uuid)
    WITH CHECK (society_id = current_setting('app.current_society', true)::uuid);
