-- =============================================================================
-- V14__announcements.sql - society announcements with building/flat targeting
-- (task 19.1; Req 6.1-6.7)
-- =============================================================================
--
-- One row per published announcement of a Society. The target scope decides who sees it and
-- who is notified (one in-app notification per targeted resident, Req 6.3):
--   * society  - every resident of the owning Society (Req 6.4); target_id IS NULL
--   * building - residents of flats in that building (Req 6.5); target_id = buildings.id
--   * flat     - residents of that flat (Req 6.5); target_id = flats.id
-- target_id is polymorphic, so it carries no FK; the service validates it against the current
-- Tenant_Context before inserting and rejects a missing/foreign target with nothing written
-- (Req 6.6). The CHECKs below are the storage backstop for the Req 6.2 field limits.
--
-- TENANT-OWNED, V5 convention: NOT NULL society_id FK, ENABLE + FORCE RLS, tenant_isolation
-- policy. Runtime-role DML grants come from ALTER DEFAULT PRIVILEGES (infra/db-init).
-- =============================================================================

CREATE TABLE announcements (
    id                   UUID         NOT NULL DEFAULT uuid_generate_v7(),
    society_id           UUID         NOT NULL,
    title                TEXT         NOT NULL,
    body                 TEXT         NOT NULL DEFAULT '',
    target_type          TEXT         NOT NULL,
    target_id            UUID         NULL,
    published_by_user_id UUID         NULL,
    published_at         TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT pk_announcements PRIMARY KEY (id),
    CONSTRAINT fk_announcements_society FOREIGN KEY (society_id) REFERENCES societies(id),
    CONSTRAINT fk_announcements_published_by FOREIGN KEY (published_by_user_id) REFERENCES users(id),
    CONSTRAINT uq_announcements_society_id UNIQUE (society_id, id),
    -- Req 6.2: non-empty title of at most 200 characters, body of at most 5,000 characters.
    CONSTRAINT ck_announcements_title_len CHECK (length(btrim(title)) BETWEEN 1 AND 200),
    CONSTRAINT ck_announcements_body_len CHECK (length(body) <= 5000),
    CONSTRAINT ck_announcements_target_type CHECK (target_type IN ('society', 'building', 'flat')),
    -- A society-wide announcement has no target id; a building/flat one always has one.
    CONSTRAINT ck_announcements_target_id CHECK ((target_type = 'society') = (target_id IS NULL))
);

-- Newest-first society list (design IX (society_id, published_at)).
CREATE INDEX ix_announcements_society_published
    ON announcements (society_id, published_at DESC);
-- Resident-scoped list: announcements aimed at the resident's buildings/flats.
CREATE INDEX ix_announcements_society_target
    ON announcements (society_id, target_type, target_id);

-- Row-Level Security (V5 convention, mandatory for every tenant-owned table).
ALTER TABLE announcements ENABLE ROW LEVEL SECURITY;
ALTER TABLE announcements FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON announcements
    USING      (society_id = current_setting('app.current_society', true)::uuid)
    WITH CHECK (society_id = current_setting('app.current_society', true)::uuid);
