-- =============================================================================
-- V10__buildings_flats.sql - society property structure (task 15.1; Req 4.2-4.8, 1.1)
-- =============================================================================
--
-- Hierarchy (Req 4.6): Society -> Building (a.k.a. wing/block) -> Flat (a.k.a. unit).
-- Both tables are TENANT-OWNED and follow the V5 convention: NOT NULL society_id FK,
-- ENABLE + FORCE RLS, and the tenant_isolation policy.
--
-- Integrity rules enforced in the database (not only in the service):
--   * Building names are unique per society, case-insensitively.
--   * Flat identifiers are unique per building, case-insensitively (Req 4.4).
--   * A flat's (society_id, building_id) must reference a building of the SAME society, via a
--     composite FK onto buildings(society_id, id). A flat can therefore never be attached to
--     another tenant's building, even by a buggy write.
--   * Deleting a building that still has flats is RESTRICTed (history preserved; Req 4.5).
--     Deleting a flat with active resident associations is rejected by the service (Req 4.8)
--     and, once resident_associations exists, by its FK.
-- =============================================================================

CREATE TABLE buildings (
    id         UUID         NOT NULL DEFAULT uuid_generate_v7(),
    society_id UUID         NOT NULL,
    name       TEXT         NOT NULL,
    wing       TEXT         NULL,
    created_at TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT pk_buildings PRIMARY KEY (id),
    CONSTRAINT fk_buildings_society FOREIGN KEY (society_id) REFERENCES societies(id),
    -- Target for the flats composite FK (same-society guarantee).
    CONSTRAINT uq_buildings_society_id UNIQUE (society_id, id),
    CONSTRAINT ck_buildings_name_len CHECK (length(btrim(name)) BETWEEN 1 AND 100),
    CONSTRAINT ck_buildings_wing_len CHECK (wing IS NULL OR length(btrim(wing)) BETWEEN 1 AND 50)
);

CREATE UNIQUE INDEX ux_buildings_society_name ON buildings (society_id, lower(name));

CREATE TRIGGER trg_buildings_set_updated_at
    BEFORE UPDATE ON buildings FOR EACH ROW EXECUTE FUNCTION set_updated_at();

CREATE TABLE flats (
    id          UUID          NOT NULL DEFAULT uuid_generate_v7(),
    society_id  UUID          NOT NULL,
    building_id UUID          NOT NULL,
    identifier  TEXT          NOT NULL,
    floor       INTEGER       NULL,
    -- Carpet/built-up area in square feet, used by area-based charge rules (task 22.x).
    area_sq_ft  NUMERIC(10,2) NULL,
    created_at  TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ   NOT NULL DEFAULT now(),

    CONSTRAINT pk_flats PRIMARY KEY (id),
    CONSTRAINT fk_flats_society FOREIGN KEY (society_id) REFERENCES societies(id),
    CONSTRAINT fk_flats_building_same_society
        FOREIGN KEY (society_id, building_id) REFERENCES buildings (society_id, id) ON DELETE RESTRICT,
    CONSTRAINT uq_flats_society_id UNIQUE (society_id, id),
    CONSTRAINT ck_flats_identifier_len CHECK (length(btrim(identifier)) BETWEEN 1 AND 50),
    CONSTRAINT ck_flats_floor_range CHECK (floor IS NULL OR floor BETWEEN -5 AND 300),
    CONSTRAINT ck_flats_area_positive CHECK (area_sq_ft IS NULL OR area_sq_ft > 0)
);

CREATE UNIQUE INDEX ux_flats_building_identifier ON flats (building_id, lower(identifier));
CREATE INDEX ix_flats_society_building ON flats (society_id, building_id);

CREATE TRIGGER trg_flats_set_updated_at
    BEFORE UPDATE ON flats FOR EACH ROW EXECUTE FUNCTION set_updated_at();

-- Row-Level Security (V5 convention, mandatory for every tenant-owned table).
ALTER TABLE buildings ENABLE ROW LEVEL SECURITY;
ALTER TABLE buildings FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON buildings
    USING      (society_id = current_setting('app.current_society', true)::uuid)
    WITH CHECK (society_id = current_setting('app.current_society', true)::uuid);

ALTER TABLE flats ENABLE ROW LEVEL SECURITY;
ALTER TABLE flats FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON flats
    USING      (society_id = current_setting('app.current_society', true)::uuid)
    WITH CHECK (society_id = current_setting('app.current_society', true)::uuid);
