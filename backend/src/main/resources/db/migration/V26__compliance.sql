-- =============================================================================
-- V26__compliance.sql - grievance, breach, processor, and children's-data capabilities
-- (task 36.2; Req 25.4, 25.6, 25.7, 25.8, 25.9)
-- LEGAL-REVIEW-PENDING: capability only, not a compliance claim (RD10, OQ10).
-- =============================================================================
--
-- grievances          TENANT-OWNED. A Data_Principal raises a concern; a handler moves it through
--                     OPEN -> IN_PROGRESS -> RESOLVED -> CLOSED (Req 25.4).
-- children_data_flags TENANT-OWNED. A configured policy marks a Data_Principal as a child and names
--                     the handling to apply (Req 25.8).
-- breach_records      PLATFORM-LEVEL shape (design: society_id nullable). A NULL society_id is a
--                     platform-wide breach recorded by a Platform_Admin; a non-null society_id is a
--                     breach affecting one Society. Like retention_policies (V23) it is not forced
--                     through the per-request tenant_isolation policy, because a NULL-society row
--                     belongs to no tenant. The service filters every query by society explicitly.
-- processor_records   PLATFORM-LEVEL shape, same ownership rules as breach_records (Req 25.7).
--
-- No GRANTs here: runtime-role privileges come from ALTER DEFAULT PRIVILEGES (infra/db-init).
-- =============================================================================

CREATE TABLE grievances (
    id                 UUID         NOT NULL DEFAULT uuid_generate_v7(),
    society_id         UUID         NOT NULL,
    raised_by_user_id  UUID         NOT NULL,
    details            TEXT         NOT NULL,
    status             TEXT         NOT NULL DEFAULT 'OPEN',
    resolution_note    TEXT         NULL,
    handled_by_user_id UUID         NULL,
    handled_at         TIMESTAMPTZ  NULL,
    version            BIGINT       NOT NULL DEFAULT 0,
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT pk_grievances PRIMARY KEY (id),
    CONSTRAINT fk_grievances_society FOREIGN KEY (society_id) REFERENCES societies(id),
    CONSTRAINT fk_grievances_raised_by FOREIGN KEY (raised_by_user_id) REFERENCES users(id),
    CONSTRAINT fk_grievances_handled_by FOREIGN KEY (handled_by_user_id) REFERENCES users(id),
    CONSTRAINT ck_grievances_details CHECK (length(details) BETWEEN 1 AND 2000),
    CONSTRAINT ck_grievances_status CHECK (status IN ('OPEN', 'IN_PROGRESS', 'RESOLVED', 'CLOSED'))
);

CREATE INDEX ix_grievances_society_status_created ON grievances (society_id, status, created_at DESC);
CREATE INDEX ix_grievances_society_raised_by ON grievances (society_id, raised_by_user_id);

CREATE TRIGGER trg_grievances_set_updated_at
    BEFORE UPDATE ON grievances FOR EACH ROW EXECUTE FUNCTION set_updated_at();

ALTER TABLE grievances ENABLE ROW LEVEL SECURITY;
ALTER TABLE grievances FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON grievances
    USING      (society_id = current_setting('app.current_society', true)::uuid)
    WITH CHECK (society_id = current_setting('app.current_society', true)::uuid);

CREATE TABLE children_data_flags (
    id                 UUID         NOT NULL DEFAULT uuid_generate_v7(),
    society_id         UUID         NOT NULL,
    subject_user_id    UUID         NOT NULL,
    handling           TEXT         NOT NULL,
    flagged_by_user_id UUID         NOT NULL,
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT pk_children_data_flags PRIMARY KEY (id),
    CONSTRAINT fk_children_data_flags_society FOREIGN KEY (society_id) REFERENCES societies(id),
    CONSTRAINT fk_children_data_flags_subject FOREIGN KEY (subject_user_id) REFERENCES users(id),
    CONSTRAINT fk_children_data_flags_flagged_by FOREIGN KEY (flagged_by_user_id) REFERENCES users(id),
    CONSTRAINT uq_children_data_flags_subject UNIQUE (society_id, subject_user_id),
    CONSTRAINT ck_children_data_flags_handling
        CHECK (handling IN ('GUARDIAN_CONSENT_REQUIRED', 'RESTRICT_PROCESSING'))
);

CREATE TRIGGER trg_children_data_flags_set_updated_at
    BEFORE UPDATE ON children_data_flags FOR EACH ROW EXECUTE FUNCTION set_updated_at();

ALTER TABLE children_data_flags ENABLE ROW LEVEL SECURITY;
ALTER TABLE children_data_flags FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON children_data_flags
    USING      (society_id = current_setting('app.current_society', true)::uuid)
    WITH CHECK (society_id = current_setting('app.current_society', true)::uuid);

CREATE TABLE breach_records (
    id                  UUID         NOT NULL DEFAULT uuid_generate_v7(),
    -- NULL => platform-wide breach; non-null => breach affecting one Society.
    society_id          UUID         NULL,
    detected_at         TIMESTAMPTZ  NOT NULL,
    summary             TEXT         NOT NULL,
    notified_at         TIMESTAMPTZ  NULL,
    recorded_by_user_id UUID         NOT NULL,
    notified_by_user_id UUID         NULL,
    version             BIGINT       NOT NULL DEFAULT 0,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT pk_breach_records PRIMARY KEY (id),
    CONSTRAINT fk_breach_records_society FOREIGN KEY (society_id) REFERENCES societies(id),
    CONSTRAINT fk_breach_records_recorded_by FOREIGN KEY (recorded_by_user_id) REFERENCES users(id),
    CONSTRAINT fk_breach_records_notified_by FOREIGN KEY (notified_by_user_id) REFERENCES users(id),
    CONSTRAINT ck_breach_records_summary CHECK (length(summary) BETWEEN 1 AND 2000),
    CONSTRAINT ck_breach_records_notified CHECK (notified_at IS NULL OR notified_at >= detected_at)
);

CREATE INDEX ix_breach_records_society_detected ON breach_records (society_id, detected_at DESC);

CREATE TRIGGER trg_breach_records_set_updated_at
    BEFORE UPDATE ON breach_records FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TABLE processor_records (
    id                  UUID         NOT NULL DEFAULT uuid_generate_v7(),
    -- NULL => platform-level processor/vendor; non-null => engaged by one Society.
    society_id          UUID         NULL,
    vendor              TEXT         NOT NULL,
    purpose             TEXT         NOT NULL,
    recorded_by_user_id UUID         NOT NULL,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT pk_processor_records PRIMARY KEY (id),
    CONSTRAINT fk_processor_records_society FOREIGN KEY (society_id) REFERENCES societies(id),
    CONSTRAINT fk_processor_records_recorded_by FOREIGN KEY (recorded_by_user_id) REFERENCES users(id),
    CONSTRAINT ck_processor_records_vendor CHECK (length(vendor) BETWEEN 1 AND 200),
    CONSTRAINT ck_processor_records_purpose CHECK (length(purpose) BETWEEN 1 AND 1000)
);

CREATE INDEX ix_processor_records_society ON processor_records (society_id, created_at DESC);

CREATE TRIGGER trg_processor_records_set_updated_at
    BEFORE UPDATE ON processor_records FOR EACH ROW EXECUTE FUNCTION set_updated_at();
