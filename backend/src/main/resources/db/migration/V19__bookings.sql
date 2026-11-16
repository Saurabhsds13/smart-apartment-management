-- =============================================================================
-- V19__bookings.sql - facility bookings with database-level conflict prevention
-- (task 29.2; Req 12.2-12.11, BR5, ADR-5)
-- =============================================================================
--
-- One row per booking of a facility for the half-open window [start_at, end_at), requested for
-- a flat of the same society. Lifecycle (service-enforced, see BookingStatus):
--
--     pending   --approve--> confirmed --no-show (after end_at)--> no_show
--     pending   --reject---> rejected
--     pending | confirmed --cancel (before start_at)--> cancelled
--
-- A new booking starts 'confirmed' when the facility's approval policy is 'auto' (Req 12.2) and
-- 'pending' when it is 'staff_approval' (Req 12.3).
--
-- Conflict prevention (Req 12.7, 12.8, BR5, ADR-5): the exclusion constraint
-- ex_bookings_no_overlap forbids two rows of the same facility whose windows overlap while both
-- are in a window-holding state ('pending' or 'confirmed'). The range is half-open '[)', so
-- back-to-back bookings (one ending at 10:00, the next starting at 10:00) do not conflict. Two
-- concurrent overlapping inserts cannot both commit: the loser fails with SQLSTATE 23P01
-- (exclusion_violation), which the service maps to 409 Conflict. Rejecting, cancelling, or
-- marking no-show moves the row out of the holding states and so releases the window
-- (Req 12.5, 12.9). The GiST index requires btree_gist (created in V1__baseline.sql) for the
-- uuid equality operator.
--
-- Other integrity rules enforced in the database (not only in the service):
--   * (society_id, facility_id) references a facility of the SAME society via
--     facilities(society_id, id) (uq_facilities_society_id, V18); (society_id, flat_id)
--     references a flat of the SAME society via flats(society_id, id) (uq_flats_society_id, V10).
--     Facilities and flats with bookings cannot be deleted (RESTRICT): history is preserved.
--   * start_at < end_at (Req 12.6); attendees > 0 (the upper bound, the facility capacity, is
--     validated by the service because it is configuration that may change later).
--   * the decision (approve/reject) actor and time are set together; a rejected booking always
--     carries them. Cancellation and no-show actor/time are set exactly in those states.
--   * version supports optimistic locking of concurrent transitions (design "Optimistic locking").
--
-- TENANT-OWNED, V5 convention: NOT NULL society_id FK, ENABLE + FORCE RLS, tenant_isolation
-- policy. Runtime-role DML grants come from ALTER DEFAULT PRIVILEGES (infra/db-init).
-- =============================================================================

CREATE TABLE bookings (
    id                           UUID         NOT NULL DEFAULT uuid_generate_v7(),
    society_id                   UUID         NOT NULL,
    facility_id                  UUID         NOT NULL,
    flat_id                      UUID         NOT NULL,
    requested_by_user_id         UUID         NOT NULL,
    start_at                     TIMESTAMPTZ  NOT NULL,
    end_at                       TIMESTAMPTZ  NOT NULL,
    attendees                    INTEGER      NOT NULL DEFAULT 1,
    status                       TEXT         NOT NULL,
    decided_by_user_id           UUID         NULL,
    decided_at                   TIMESTAMPTZ  NULL,
    cancelled_by_user_id         UUID         NULL,
    cancelled_at                 TIMESTAMPTZ  NULL,
    no_show_recorded_by_user_id  UUID         NULL,
    no_show_recorded_at          TIMESTAMPTZ  NULL,
    version                      BIGINT       NOT NULL DEFAULT 0,
    created_at                   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at                   TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT pk_bookings PRIMARY KEY (id),
    CONSTRAINT fk_bookings_society FOREIGN KEY (society_id) REFERENCES societies(id),
    CONSTRAINT fk_bookings_facility_same_society
        FOREIGN KEY (society_id, facility_id) REFERENCES facilities (society_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_bookings_flat_same_society
        FOREIGN KEY (society_id, flat_id) REFERENCES flats (society_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_bookings_requested_by FOREIGN KEY (requested_by_user_id) REFERENCES users(id),
    CONSTRAINT fk_bookings_decided_by FOREIGN KEY (decided_by_user_id) REFERENCES users(id),
    CONSTRAINT fk_bookings_cancelled_by FOREIGN KEY (cancelled_by_user_id) REFERENCES users(id),
    CONSTRAINT fk_bookings_no_show_recorded_by
        FOREIGN KEY (no_show_recorded_by_user_id) REFERENCES users(id),
    -- Req 12.6: a booking window is a non-empty interval.
    CONSTRAINT ck_bookings_window CHECK (start_at < end_at),
    CONSTRAINT ck_bookings_attendees CHECK (attendees > 0),
    CONSTRAINT ck_bookings_status
        CHECK (status IN ('pending', 'confirmed', 'rejected', 'cancelled', 'no_show')),
    -- Approve/reject record who decided and when; a rejection is always a recorded decision.
    CONSTRAINT ck_bookings_decision
        CHECK ((decided_at IS NULL) = (decided_by_user_id IS NULL)
           AND (status <> 'rejected' OR decided_at IS NOT NULL)
           AND (status <> 'pending' OR decided_at IS NULL)),
    CONSTRAINT ck_bookings_cancellation
        CHECK ((status = 'cancelled') = (cancelled_at IS NOT NULL)
           AND (cancelled_at IS NULL) = (cancelled_by_user_id IS NULL)),
    CONSTRAINT ck_bookings_no_show
        CHECK ((status = 'no_show') = (no_show_recorded_at IS NOT NULL)
           AND (no_show_recorded_at IS NULL) = (no_show_recorded_by_user_id IS NULL)),
    CONSTRAINT ck_bookings_version CHECK (version >= 0),
    -- Req 12.7, 12.8, BR5, ADR-5: no two window-holding bookings of a facility overlap.
    CONSTRAINT ex_bookings_no_overlap EXCLUDE USING gist (
        facility_id WITH =,
        tstzrange(start_at, end_at, '[)') WITH &&
    ) WHERE (status IN ('pending', 'confirmed'))
);

-- Tenant-first lookups (design IX): per-facility calendar, per-flat history, status queues.
CREATE INDEX ix_bookings_society_facility_start
    ON bookings (society_id, facility_id, start_at);
CREATE INDEX ix_bookings_society_flat_start
    ON bookings (society_id, flat_id, start_at);
CREATE INDEX ix_bookings_society_status_start
    ON bookings (society_id, status, start_at);

CREATE TRIGGER trg_bookings_set_updated_at
    BEFORE UPDATE ON bookings FOR EACH ROW EXECUTE FUNCTION set_updated_at();

-- Row-Level Security (V5 convention, mandatory for every tenant-owned table).
ALTER TABLE bookings ENABLE ROW LEVEL SECURITY;
ALTER TABLE bookings FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON bookings
    USING      (society_id = current_setting('app.current_society', true)::uuid)
    WITH CHECK (society_id = current_setting('app.current_society', true)::uuid);
