-- =============================================================================
-- V27__import_batches.sql - history of committed CSV data imports
-- (task 39.2; Req 4.1, 13.1)
-- =============================================================================
--
-- import_batches TENANT-OWNED. One row per committed bulk import (flats or residents). Only counts
-- are kept: the uploaded file is parsed in memory and never stored, so no personal data is held here
-- beyond the importing user's id.
--
-- No GRANTs here: runtime-role privileges come from ALTER DEFAULT PRIVILEGES (infra/db-init).
-- =============================================================================
CREATE TABLE import_batches (
    id                   UUID         NOT NULL DEFAULT uuid_generate_v7(),
    society_id           UUID         NOT NULL,
    kind                 TEXT         NOT NULL,
    total_rows           INTEGER      NOT NULL,
    created_buildings    INTEGER      NOT NULL DEFAULT 0,
    created_records      INTEGER      NOT NULL DEFAULT 0,
    imported_by_user_id  UUID         NOT NULL,
    created_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT pk_import_batches PRIMARY KEY (id),
    CONSTRAINT fk_import_batches_society FOREIGN KEY (society_id) REFERENCES societies(id),
    CONSTRAINT fk_import_batches_user FOREIGN KEY (imported_by_user_id) REFERENCES users(id),
    CONSTRAINT ck_import_batches_kind CHECK (kind IN ('FLATS', 'RESIDENTS')),
    CONSTRAINT ck_import_batches_counts
        CHECK (total_rows >= 0 AND created_buildings >= 0 AND created_records >= 0)
);

CREATE INDEX ix_import_batches_society_created ON import_batches (society_id, created_at DESC);

ALTER TABLE import_batches ENABLE ROW LEVEL SECURITY;
ALTER TABLE import_batches FORCE  ROW LEVEL SECURITY;

CREATE POLICY tenant_isolation ON import_batches
    USING      (society_id = current_setting('app.current_society', true)::uuid)
    WITH CHECK (society_id = current_setting('app.current_society', true)::uuid);