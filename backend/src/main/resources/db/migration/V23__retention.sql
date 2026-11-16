-- =============================================================================
-- V23__retention.sql - category-specific retention policies and job-run status
-- (task 35.1; Req 1.10, 18.4, 20.3, 20.5, 25.5, BR14)
-- =============================================================================
--
-- Two tables support the retention subsystem (design "Data Retention and Privacy Controls",
-- "Background Processing and Scheduled Jobs"):
--
-- retention_policies: the configurable per-category retention window. A policy row with a NULL
--   society_id is the PLATFORM DEFAULT for that category; a row with a non-null society_id is a
--   per-society OVERRIDE. The service resolves the effective window as
--   society-override -> platform-default-row -> code's approved default (RD4). The approved
--   provisional defaults (RD4) are seeded here as the NULL-society default rows:
--     audit_security 12 months, visitor 90 days, notification 12 months, temp_upload 30 days.
--   Windows are stored as retention_days (months are expressed as 30-day multiples for a single,
--   simple unit; the human labels above are the RD4 descriptions).
--
-- retention_job_runs: one row per (society, category) execution of a retention job, carrying the
--   bulk/async status pending -> in_progress -> succeeded | failed (Req 20.3, 20.5), the start and
--   finish times, the number of rows removed/anonymized, and, on failure, the captured error. A
--   failure in one (society, category) run is recorded on its own row and never aborts or leaks
--   into another society's run (Req 1.10).
--
-- retention_policies is deliberately NOT tenant-owned RLS-wise in the same way domain tables are:
-- it must hold a platform-default row (society_id IS NULL) that belongs to no single society, and
-- it is read/written only by the privileged retention subsystem, never by resident-facing
-- requests. It therefore uses a nullable society_id and is not forced through the per-request
-- tenant_isolation policy. retention_job_runs is operational job metadata with the same ownership
-- shape (society_id NOT NULL per run, but written by the job subsystem, not tenant requests).
--
-- No GRANTs here: runtime-role privileges come from the operational ALTER DEFAULT PRIVILEGES
-- (infra/db-init, infra/README.md), consistent with every other migration.
-- =============================================================================

CREATE TABLE retention_policies (
    id             UUID         NOT NULL DEFAULT uuid_generate_v7(),
    -- NULL => platform default for the category; non-null => per-society override.
    society_id     UUID         NULL,
    category       TEXT         NOT NULL,
    retention_days INTEGER      NOT NULL,
    enabled        BOOLEAN      NOT NULL DEFAULT true,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT pk_retention_policies PRIMARY KEY (id),
    CONSTRAINT fk_retention_policies_society FOREIGN KEY (society_id) REFERENCES societies(id),
    CONSTRAINT ck_retention_policies_category
        CHECK (category IN ('audit_security', 'visitor', 'notification', 'temp_upload')),
    CONSTRAINT ck_retention_policies_days CHECK (retention_days > 0)
);

-- Exactly one policy row per (society, category); and exactly one platform default per category.
CREATE UNIQUE INDEX uq_retention_policies_society_category
    ON retention_policies (society_id, category)
    WHERE society_id IS NOT NULL;
CREATE UNIQUE INDEX uq_retention_policies_default_category
    ON retention_policies (category)
    WHERE society_id IS NULL;

CREATE TRIGGER trg_retention_policies_set_updated_at
    BEFORE UPDATE ON retention_policies FOR EACH ROW EXECUTE FUNCTION set_updated_at();

-- RD4 provisional approved defaults as the platform-default (NULL society) rows. Months are
-- expressed as 30-day multiples: 12 months = 360 days, 90 days, 12 months = 360 days, 30 days.
INSERT INTO retention_policies (society_id, category, retention_days) VALUES
    (NULL, 'audit_security', 360),
    (NULL, 'visitor',         90),
    (NULL, 'notification',   360),
    (NULL, 'temp_upload',     30);

CREATE TABLE retention_job_runs (
    id             UUID         NOT NULL DEFAULT uuid_generate_v7(),
    society_id     UUID         NOT NULL,
    category       TEXT         NOT NULL,
    status         TEXT         NOT NULL DEFAULT 'pending',
    started_at     TIMESTAMPTZ  NULL,
    finished_at    TIMESTAMPTZ  NULL,
    removed_count  INTEGER      NOT NULL DEFAULT 0,
    error          TEXT         NULL,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT pk_retention_job_runs PRIMARY KEY (id),
    CONSTRAINT fk_retention_job_runs_society FOREIGN KEY (society_id) REFERENCES societies(id),
    CONSTRAINT ck_retention_job_runs_category
        CHECK (category IN ('audit_security', 'visitor', 'notification', 'temp_upload')),
    CONSTRAINT ck_retention_job_runs_status
        CHECK (status IN ('pending', 'in_progress', 'succeeded', 'failed')),
    CONSTRAINT ck_retention_job_runs_removed CHECK (removed_count >= 0),
    -- An error is recorded only on a failed run; a succeeded run carries none.
    CONSTRAINT ck_retention_job_runs_error CHECK (error IS NULL OR status = 'failed')
);

-- Tenant-first lookups: the newest runs for a society, and per (society, category) history.
CREATE INDEX ix_retention_job_runs_society_created
    ON retention_job_runs (society_id, created_at DESC);
CREATE INDEX ix_retention_job_runs_society_category
    ON retention_job_runs (society_id, category);
