-- =============================================================================
-- V1001__dev_demo_property.sql - DEVELOPMENT-ONLY demo buildings, flats, residents,
-- charge rule and facility (task 41.1). See V1000 for the local-profile-only note.
-- =============================================================================

SELECT set_config('app.current_society', '00000000-0000-7000-8000-000000000001', true);

INSERT INTO buildings (id, society_id, name, wing) VALUES
    ('00000000-0000-7000-8000-000000000301', '00000000-0000-7000-8000-000000000001', 'Tower A', 'A'),
    ('00000000-0000-7000-8000-000000000302', '00000000-0000-7000-8000-000000000001', 'Tower B', 'B');

INSERT INTO flats (id, society_id, building_id, identifier, floor, area_sq_ft) VALUES
    ('00000000-0000-7000-8000-000000000401', '00000000-0000-7000-8000-000000000001', '00000000-0000-7000-8000-000000000301', 'A-101', 1, 950.00),
    ('00000000-0000-7000-8000-000000000402', '00000000-0000-7000-8000-000000000001', '00000000-0000-7000-8000-000000000301', 'A-102', 1, 1100.00),
    ('00000000-0000-7000-8000-000000000403', '00000000-0000-7000-8000-000000000001', '00000000-0000-7000-8000-000000000301', 'A-201', 2, 950.00),
    ('00000000-0000-7000-8000-000000000404', '00000000-0000-7000-8000-000000000001', '00000000-0000-7000-8000-000000000302', 'B-101', 1, 1250.00),
    ('00000000-0000-7000-8000-000000000405', '00000000-0000-7000-8000-000000000001', '00000000-0000-7000-8000-000000000302', 'B-102', 1, 1250.00);

-- Resident-flat associations: owner lives in A-101; owner2 owns A-102 which tenant rents.
INSERT INTO resident_associations (id, society_id, flat_id, user_id, relation, start_at) VALUES
    ('00000000-0000-7000-8000-000000000501', '00000000-0000-7000-8000-000000000001', '00000000-0000-7000-8000-000000000401', '00000000-0000-7000-8000-000000000106', 'owner',  now() - interval '400 days'),
    ('00000000-0000-7000-8000-000000000502', '00000000-0000-7000-8000-000000000001', '00000000-0000-7000-8000-000000000402', '00000000-0000-7000-8000-000000000107', 'owner',  now() - interval '300 days'),
    ('00000000-0000-7000-8000-000000000503', '00000000-0000-7000-8000-000000000001', '00000000-0000-7000-8000-000000000402', '00000000-0000-7000-8000-000000000108', 'tenant', now() - interval '120 days');

-- Active monthly maintenance charge rule (flat INR amount per unit, effective 3 months ago).
INSERT INTO charge_rules (id, society_id, name, active) VALUES
    ('00000000-0000-7000-8000-000000000601', '00000000-0000-7000-8000-000000000001', 'Monthly Maintenance', true);

INSERT INTO charge_rule_versions (id, society_id, charge_rule_id, computation_type, amount, params, effective_from, created_by_user_id) VALUES
    ('00000000-0000-7000-8000-000000000611', '00000000-0000-7000-8000-000000000001', '00000000-0000-7000-8000-000000000601',
     'equal_per_unit', 2500.00, '{}'::jsonb, date_trunc('month', current_date - interval '3 months')::date,
     '00000000-0000-7000-8000-000000000102');

-- Bookable facility (manager approval required).
INSERT INTO facilities (id, society_id, name, approval_policy, capacity, bookable_window, active) VALUES
    ('00000000-0000-7000-8000-000000000701', '00000000-0000-7000-8000-000000000001', 'Clubhouse', 'staff_approval', 40,
     '{"openTime":"06:00","closeTime":"22:00","maxAdvanceDays":30,"minDurationMinutes":60,"maxDurationMinutes":240,"slotMinutes":60}'::jsonb,
     true);
