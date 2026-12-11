-- =============================================================================
-- V1002__dev_demo_operations.sql - DEVELOPMENT-ONLY sample announcements, maintenance
-- requests and visitors (task 41.1). See V1000 for the local-profile-only note.
-- =============================================================================

SELECT set_config('app.current_society', '00000000-0000-7000-8000-000000000001', true);

INSERT INTO announcements (id, society_id, title, body, target_type, target_id, published_by_user_id, published_at) VALUES
    ('00000000-0000-7000-8000-000000000801', '00000000-0000-7000-8000-000000000001',
     'Welcome to Sunrise Heights', 'This is a demo announcement visible to every resident of the society.',
     'society', NULL, '00000000-0000-7000-8000-000000000102', now() - interval '3 days'),
    ('00000000-0000-7000-8000-000000000802', '00000000-0000-7000-8000-000000000001',
     'Tower A water tank cleaning', 'Water supply in Tower A will be paused on Saturday from 10:00 to 13:00.',
     'building', '00000000-0000-7000-8000-000000000301', '00000000-0000-7000-8000-000000000102', now() - interval '1 day');

-- Maintenance requests: open requires no assignee; assigned/in_progress require one.
INSERT INTO maintenance_requests (id, society_id, flat_id, requested_by_user_id, description, status, assignee_user_id, status_updated_at) VALUES
    ('00000000-0000-7000-8000-000000000901', '00000000-0000-7000-8000-000000000001', '00000000-0000-7000-8000-000000000402',
     '00000000-0000-7000-8000-000000000108', 'Kitchen tap is leaking.', 'open', NULL, now() - interval '2 days'),
    ('00000000-0000-7000-8000-000000000902', '00000000-0000-7000-8000-000000000001', '00000000-0000-7000-8000-000000000401',
     '00000000-0000-7000-8000-000000000106', 'Living room ceiling light flickers.', 'assigned',
     '00000000-0000-7000-8000-000000000109', now() - interval '1 day'),
    ('00000000-0000-7000-8000-000000000903', '00000000-0000-7000-8000-000000000001', NULL,
     '00000000-0000-7000-8000-000000000103', 'Replace the lobby lights in Tower B.', 'in_progress',
     '00000000-0000-7000-8000-000000000109', now() - interval '6 hours');

-- Visitors: one currently inside awaiting a decision, one who already left (approved).
INSERT INTO visitor_records (id, society_id, flat_id, visitor_name, contact, status, entry_at, entry_recorded_by_user_id,
                             exit_at, exit_recorded_by_user_id, decision, decision_at, decided_by_user_id) VALUES
    ('00000000-0000-7000-8000-000000000a01', '00000000-0000-7000-8000-000000000001', '00000000-0000-7000-8000-000000000402',
     'Rahul Verma', '9876543210', 'inside', now() - interval '20 minutes', '00000000-0000-7000-8000-000000000104',
     NULL, NULL, NULL, NULL, NULL),
    ('00000000-0000-7000-8000-000000000a02', '00000000-0000-7000-8000-000000000001', '00000000-0000-7000-8000-000000000401',
     'Swiggy Delivery', NULL, 'exited', now() - interval '5 hours', '00000000-0000-7000-8000-000000000104',
     now() - interval '4 hours 50 minutes', '00000000-0000-7000-8000-000000000104',
     'approved', now() - interval '4 hours 58 minutes', '00000000-0000-7000-8000-000000000106');
