-- =============================================================================
-- V18__facilities.sql - bookable facilities (amenities) of a Society
-- (task 29.1; Req 12.1, RD7)
-- =============================================================================
--
-- One row per facility (clubhouse, hall, court, ...) configured by a Society_Admin or
-- Facility_Manager under the owning Society (Req 12.1). Each facility carries:
--   * approval_policy - 'auto' (eligible bookings auto-confirm, Req 12.2) or 'staff_approval'
--                       (bookings start pending until a manager approves, Req 12.3, RD7).
--   * capacity        - the configured capacity of the facility (maximum attendees of one
--                       booking), a positive integer (Req 12.1, 12.6).
--   * bookable_window - the facility's booking rules as a JSON object (Req 12.2, 12.6), always
--                       written by the service from the typed BookableWindow value object:
--                         openTime / closeTime   daily hours "HH:mm" in IST (Asia/Kolkata);
--                                                closeTime "00:00" means "until midnight"
--                         maxAdvanceDays         how many IST calendar days ahead a booking may start
--                         minDurationMinutes /   duration bounds of one booking
--                         maxDurationMinutes
--                         slotMinutes            granularity: start aligned to openTime + k*slot,
--                                                duration a multiple of the slot
--                       The service validates the full structure; the CHECK below is the
--                       storage-level backstop (an object carrying every required key).
--   * active          - facilities are deactivated, never deleted, so booking history stays
--                       attached (bookings arrive in task 29.2).
--
-- Integrity rules enforced in the database (not only in the service):
--   * name is trimmed 1-100 characters and unique per society case-insensitively.
--   * approval_policy is one of auto / staff_approval; capacity > 0.
--   * UNIQUE (society_id, id) is the target of the future bookings composite FK
--     (same-society guarantee, task 29.2). The bookings exclusion constraint will need the
--     btree_gist extension, which is already created in V1__baseline.sql.
--
-- TENANT-OWNED, V5 convention: NOT NULL society_id FK, ENABLE + FORCE RLS, tenant_isolation
-- policy. Runtime-role DML grants come from ALTER DEFAULT PRIVILEGES (infra/db-init).
-- =============================================================================

CREATE TABLE facilities (
    id               UUID         NOT NULL DEFAULT uuid_generate_v7(),
    society_id       UUID         NOT NULL,
    name             TEXT         NOT NULL,
    approval_policy  TEXT         NOT NULL,
    capacity         INTEGER      NOT NULL,
    bookable_window  JSONB        NOT NULL,
    active           BOOLEAN      NOT NULL DEFAULT true,
    created_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT pk_facilities PRIMARY KEY (id),
    CONSTRAINT fk_facilities_society FOREIGN KEY (society_id) REFERENCES societies(id),
    -- Target for the bookings composite FK (same-society guarantee, task 29.2).
    CONSTRAINT uq_facilities_society_id UNIQUE (society_id, id),
    CONSTRAINT ck_facilities_name_len CHECK (length(btrim(name)) BETWEEN 1 AND 100),
    CONSTRAINT ck_facilities_name_trimmed CHECK (name = btrim(name)),
    -- RD7: configurable approval policy per amenity.
    CONSTRAINT ck_facilities_approval_policy CHECK (approval_policy IN ('auto', 'staff_approval')),
    CONSTRAINT ck_facilities_capacity_positive CHECK (capacity > 0),
    CONSTRAINT ck_facilities_bookable_window_object CHECK (
        jsonb_typeof(bookable_window) = 'object'
        AND bookable_window ?& ARRAY['openTime', 'closeTime', 'maxAdvanceDays',
                                     'minDurationMinutes', 'maxDurationMinutes', 'slotMinutes'])
);

-- Case-insensitive unique name per society (backstop for the service check).
CREATE UNIQUE INDEX ux_facilities_society_name ON facilities (society_id, lower(name));
-- Tenant-first lookups (design IX): the active-facility list residents browse.
CREATE INDEX ix_facilities_society_active ON facilities (society_id, active);

CREATE TRIGGER trg_facilities_set_updated_at
    BEFORE UPDATE ON facilities FOR EACH ROW EXECUTE FUNCTION set_updated_at();

-- Row-Level Security (V5 convention, mandatory for every tenant-owned table).
ALTER TABLE facilities ENABLE ROW LEVEL SECURITY;
ALTER TABLE facilities FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON facilities
    USING      (society_id = current_setting('app.current_society', true)::uuid)
    WITH CHECK (society_id = current_setting('app.current_society', true)::uuid);
