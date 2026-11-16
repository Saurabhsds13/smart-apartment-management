-- =============================================================================
-- V11__resident_associations.sql - flat <-> resident associations with history
-- (task 16.1; Req 5.1-5.7, 4.8, BR8)
-- =============================================================================
--
-- One row per association of a user with a flat, as owner, tenant (Tenant_Resident), or family
-- member. An association is ACTIVE while end_at IS NULL. Ending an occupancy sets end_at and
-- keeps the row: history is never deleted (Req 5.5, BR8).
--
-- Integrity rules enforced in the database (not only in the service):
--   * (society_id, flat_id) references a flat of the SAME society via flats(society_id, id)
--     (uq_flats_society_id, V10). Deleting a flat that has any association - active or
--     historical - is RESTRICTed, so history is never lost by a cascade (Req 4.8, BR8).
--   * A family member hangs off an owner/tenant association of the same society
--     (parent_association_id, composite self-FK); owners and tenants have no parent.
--   * At most one ACTIVE tenant per flat (partial unique index; Req 5.6).
--   * A user holds at most one ACTIVE association per flat.
--
-- TENANT-OWNED, V5 convention: NOT NULL society_id FK, ENABLE + FORCE RLS, tenant_isolation
-- policy. Runtime-role DML grants come from ALTER DEFAULT PRIVILEGES (infra/db-init).
-- =============================================================================

CREATE TABLE resident_associations (
    id                    UUID         NOT NULL DEFAULT uuid_generate_v7(),
    society_id            UUID         NOT NULL,
    flat_id               UUID         NOT NULL,
    user_id               UUID         NOT NULL,
    relation              TEXT         NOT NULL,
    start_at              TIMESTAMPTZ  NOT NULL DEFAULT now(),
    end_at                TIMESTAMPTZ  NULL,
    parent_association_id UUID         NULL,
    created_at            TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at            TIMESTAMPTZ  NOT NULL DEFAULT now(),

    CONSTRAINT pk_resident_associations PRIMARY KEY (id),
    CONSTRAINT fk_resident_associations_society FOREIGN KEY (society_id) REFERENCES societies(id),
    CONSTRAINT fk_resident_associations_flat_same_society
        FOREIGN KEY (society_id, flat_id) REFERENCES flats (society_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_resident_associations_user FOREIGN KEY (user_id) REFERENCES users(id),
    -- Target for the parent composite self-FK (same-society guarantee).
    CONSTRAINT uq_resident_associations_society_id UNIQUE (society_id, id),
    CONSTRAINT fk_resident_associations_parent_same_society
        FOREIGN KEY (society_id, parent_association_id)
        REFERENCES resident_associations (society_id, id) ON DELETE RESTRICT,
    CONSTRAINT ck_resident_associations_relation CHECK (relation IN ('owner', 'tenant', 'family')),
    -- Family members always have a parent owner/tenant association; owners/tenants never do.
    CONSTRAINT ck_resident_associations_parent
        CHECK ((relation = 'family') = (parent_association_id IS NOT NULL)),
    CONSTRAINT ck_resident_associations_period CHECK (end_at IS NULL OR end_at >= start_at)
);

-- Req 5.6: at most one active Tenant_Resident per flat (backstop for the service check).
CREATE UNIQUE INDEX ux_resident_associations_active_tenant
    ON resident_associations (flat_id)
    WHERE relation = 'tenant' AND end_at IS NULL;

-- A user is associated with a flat at most once at a time.
CREATE UNIQUE INDEX ux_resident_associations_active_user_flat
    ON resident_associations (flat_id, user_id)
    WHERE end_at IS NULL;

-- Tenant-first lookups (design IX).
CREATE INDEX ix_resident_associations_society_flat_relation
    ON resident_associations (society_id, flat_id, relation);
CREATE INDEX ix_resident_associations_society_user
    ON resident_associations (society_id, user_id);
CREATE INDEX ix_resident_associations_society_parent
    ON resident_associations (society_id, parent_association_id)
    WHERE parent_association_id IS NOT NULL;

CREATE TRIGGER trg_resident_associations_set_updated_at
    BEFORE UPDATE ON resident_associations FOR EACH ROW EXECUTE FUNCTION set_updated_at();

-- Row-Level Security (V5 convention, mandatory for every tenant-owned table).
ALTER TABLE resident_associations ENABLE ROW LEVEL SECURITY;
ALTER TABLE resident_associations FORCE  ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON resident_associations
    USING      (society_id = current_setting('app.current_society', true)::uuid)
    WITH CHECK (society_id = current_setting('app.current_society', true)::uuid);
