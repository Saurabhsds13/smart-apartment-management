-- =============================================================================
-- V25__privacy_consent_requests.sql - consent records and data-principal requests
-- (task 36.1; Req 18.5, 18.6, 18.7, 25.1, 25.2, 25.3)
-- LEGAL-REVIEW-PENDING: capability only; DPDP interpretation needs qualified Indian counsel
-- sign-off before commercial launch (RD10, OQ10). Not a compliance claim.
-- =============================================================================
--
-- consent_records: one row per (society, data principal, processing purpose) recording the lawful
--   ground, the privacy-notice version the principal was shown, and whether the consent is
--   currently granted or withdrawn. History of changes is kept in the audit trail.
--
-- data_principal_requests: an access, correction, or erasure request about one data principal,
--   recorded with who raised it, who handled it, the outcome, and when. At most one OPEN request
--   per (society, subject, type) so a request is not duplicated while it is being handled.
--
-- Both tables are TENANT-OWNED (V5 convention): NOT NULL society_id FK, ENABLE + FORCE RLS,
-- tenant_isolation policy. Runtime-role DML grants come from ALTER DEFAULT PRIVILEGES.
-- =============================================================================

CREATE TABLE consent_records (
    id                  UUID         NOT NULL DEFAULT uuid_generate_v7(),
    society_id          UUID         NOT NULL,
    user_id             UUID         NOT NULL,
    purpose             TEXT         NOT NULL,
    lawful_ground       TEXT         NOT NULL,
    notice_version      TEXT         NOT NULL,
    status              TEXT         NOT NULL,
    granted_at          TIMESTAMPTZ  NOT NULL,
    withdrawn_at        TIMESTAMPTZ  NULL,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT pk_consent_records PRIMARY KEY (id),
    CONSTRAINT fk_consent_records_society FOREIGN KEY (society_id) REFERENCES societies(id),
    CONSTRAINT fk_consent_records_user FOREIGN KEY (user_id) REFERENCES users(id),
    CONSTRAINT uq_consent_records_subject_purpose UNIQUE (society_id, user_id, purpose),
    CONSTRAINT ck_consent_records_purpose CHECK (purpose IN (
        'ACCOUNT_AND_AUTHENTICATION', 'RESIDENT_DIRECTORY', 'BILLING_AND_PAYMENTS',
        'VISITOR_MANAGEMENT', 'COMMUNITY_COMMUNICATIONS', 'FACILITY_BOOKING')),
    CONSTRAINT ck_consent_records_ground CHECK (lawful_ground IN (
        'CONSENT', 'CONTRACT', 'LEGAL_OBLIGATION', 'LEGITIMATE_USE')),
    CONSTRAINT ck_consent_records_status CHECK (status IN ('granted', 'withdrawn')),
    CONSTRAINT ck_consent_records_notice CHECK (length(btrim(notice_version)) > 0),
    CONSTRAINT ck_consent_records_withdrawn
        CHECK ((status = 'withdrawn') = (withdrawn_at IS NOT NULL))
);

CREATE INDEX ix_consent_records_society_user ON consent_records (society_id, user_id);

CREATE TRIGGER trg_consent_records_set_updated_at
    BEFORE UPDATE ON consent_records FOR EACH ROW EXECUTE FUNCTION set_updated_at();

ALTER TABLE consent_records ENABLE ROW LEVEL SECURITY;
ALTER TABLE consent_records FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON consent_records
    USING      (society_id = current_setting('app.current_society', true)::uuid)
    WITH CHECK (society_id = current_setting('app.current_society', true)::uuid);

CREATE TABLE data_principal_requests (
    id                    UUID         NOT NULL DEFAULT uuid_generate_v7(),
    society_id            UUID         NOT NULL,
    subject_user_id       UUID         NOT NULL,
    requested_by_user_id  UUID         NOT NULL,
    request_type          TEXT         NOT NULL,
    status                TEXT         NOT NULL DEFAULT 'submitted',
    details               TEXT         NULL,
    resolution_note       TEXT         NULL,
    handled_by_user_id    UUID         NULL,
    handled_at            TIMESTAMPTZ  NULL,
    created_at            TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at            TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT pk_data_principal_requests PRIMARY KEY (id),
    CONSTRAINT fk_dpr_society FOREIGN KEY (society_id) REFERENCES societies(id),
    CONSTRAINT fk_dpr_subject FOREIGN KEY (subject_user_id) REFERENCES users(id),
    CONSTRAINT fk_dpr_requested_by FOREIGN KEY (requested_by_user_id) REFERENCES users(id),
    CONSTRAINT fk_dpr_handled_by FOREIGN KEY (handled_by_user_id) REFERENCES users(id),
    CONSTRAINT ck_dpr_type CHECK (request_type IN ('access', 'correction', 'erasure')),
    CONSTRAINT ck_dpr_status CHECK (status IN ('submitted', 'fulfilled', 'rejected')),
    CONSTRAINT ck_dpr_details CHECK (details IS NULL OR length(details) <= 2000),
    CONSTRAINT ck_dpr_note CHECK (resolution_note IS NULL OR length(resolution_note) <= 2000),
    -- A request is handled (who and when) exactly when it is no longer 'submitted'.
    CONSTRAINT ck_dpr_handled CHECK (
        (status = 'submitted' AND handled_by_user_id IS NULL AND handled_at IS NULL)
        OR (status <> 'submitted' AND handled_by_user_id IS NOT NULL AND handled_at IS NOT NULL))
);

-- One open request per (society, subject, type).
CREATE UNIQUE INDEX uq_dpr_open_per_subject_type
    ON data_principal_requests (society_id, subject_user_id, request_type)
    WHERE status = 'submitted';
CREATE INDEX ix_dpr_society_status_created
    ON data_principal_requests (society_id, status, created_at DESC);
CREATE INDEX ix_dpr_society_subject
    ON data_principal_requests (society_id, subject_user_id);

CREATE TRIGGER trg_dpr_set_updated_at
    BEFORE UPDATE ON data_principal_requests FOR EACH ROW EXECUTE FUNCTION set_updated_at();

ALTER TABLE data_principal_requests ENABLE ROW LEVEL SECURITY;
ALTER TABLE data_principal_requests FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON data_principal_requests
    USING      (society_id = current_setting('app.current_society', true)::uuid)
    WITH CHECK (society_id = current_setting('app.current_society', true)::uuid);
