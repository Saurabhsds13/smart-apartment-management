-- =============================================================================
-- V1000__dev_demo_society_and_users.sql - DEVELOPMENT-ONLY demo data (task 41.1)
-- =============================================================================
--
-- Loaded ONLY by the `local` profile (spring.flyway.locations adds classpath:db/devdata there).
-- The default and prod profiles list db/migration only, so this file never reaches them.
-- Version 1000+ keeps the demo seed after every real schema migration (V1..V27 and any future
-- V28+; the local profile enables out-of-order so later schema migrations still apply).
--
-- Demo login password for EVERY demo user:  Societix#Demo2024
-- Stored as BCrypt(cost 10) of Base64(SHA-256(password)), exactly what
-- Sha256BCryptPasswordEncoder produces/verifies (see docs/dev-demo.md).
--
-- Runs as the schema owner. RLS is FORCEd on tenant-owned tables, so the transaction binds
-- app.current_society first (a superuser would bypass RLS anyway, but this also works for a
-- non-superuser owner). Flyway runs each migration in a transaction, so is_local = true is safe.
-- =============================================================================

-- Demo society (platform-level, no RLS).
INSERT INTO societies (id, name, status) VALUES
    ('00000000-0000-7000-8000-000000000001', 'Sunrise Heights Co-operative Housing Society', 'active');

-- Demo users (platform-level, no RLS). All verified and active.
INSERT INTO users (id, email, email_verified, password_hash, full_name, status, platform_admin) VALUES
    ('00000000-0000-7000-8000-000000000101', 'platform.admin@societix.demo', true,
     '$2a$10$BjLStkkwQdE85gA0YLM.pekRe9UAaBVMYzU9vgg/Wksuo.I9npJ6q', 'Priya Platform', 'active', true),
    ('00000000-0000-7000-8000-000000000102', 'society.admin@societix.demo', true,
     '$2a$10$BjLStkkwQdE85gA0YLM.pekRe9UAaBVMYzU9vgg/Wksuo.I9npJ6q', 'Arjun Mehta', 'active', false),
    ('00000000-0000-7000-8000-000000000103', 'facility.manager@societix.demo', true,
     '$2a$10$BjLStkkwQdE85gA0YLM.pekRe9UAaBVMYzU9vgg/Wksuo.I9npJ6q', 'Farah Khan', 'active', false),
    ('00000000-0000-7000-8000-000000000104', 'guard@societix.demo', true,
     '$2a$10$BjLStkkwQdE85gA0YLM.pekRe9UAaBVMYzU9vgg/Wksuo.I9npJ6q', 'Ganesh Patil', 'active', false),
    ('00000000-0000-7000-8000-000000000105', 'accountant@societix.demo', true,
     '$2a$10$BjLStkkwQdE85gA0YLM.pekRe9UAaBVMYzU9vgg/Wksuo.I9npJ6q', 'Anita Rao', 'active', false),
    ('00000000-0000-7000-8000-000000000106', 'owner@societix.demo', true,
     '$2a$10$BjLStkkwQdE85gA0YLM.pekRe9UAaBVMYzU9vgg/Wksuo.I9npJ6q', 'Om Sharma', 'active', false),
    ('00000000-0000-7000-8000-000000000107', 'owner2@societix.demo', true,
     '$2a$10$BjLStkkwQdE85gA0YLM.pekRe9UAaBVMYzU9vgg/Wksuo.I9npJ6q', 'Kavita Iyer', 'active', false),
    ('00000000-0000-7000-8000-000000000108', 'tenant@societix.demo', true,
     '$2a$10$BjLStkkwQdE85gA0YLM.pekRe9UAaBVMYzU9vgg/Wksuo.I9npJ6q', 'Tara Nair', 'active', false),
    ('00000000-0000-7000-8000-000000000109', 'maintenance@societix.demo', true,
     '$2a$10$BjLStkkwQdE85gA0YLM.pekRe9UAaBVMYzU9vgg/Wksuo.I9npJ6q', 'Mohan Das', 'active', false);

-- Memberships are tenant-owned (RLS): bind the society for this transaction.
SELECT set_config('app.current_society', '00000000-0000-7000-8000-000000000001', true);

-- The platform admin has NO membership (platform scope, Req 1.14, 3.5).
INSERT INTO user_society_memberships (id, user_id, society_id, role, status) VALUES
    ('00000000-0000-7000-8000-000000000201', '00000000-0000-7000-8000-000000000102', '00000000-0000-7000-8000-000000000001', 'SOCIETY_ADMIN',      'active'),
    ('00000000-0000-7000-8000-000000000202', '00000000-0000-7000-8000-000000000103', '00000000-0000-7000-8000-000000000001', 'FACILITY_MANAGER',   'active'),
    ('00000000-0000-7000-8000-000000000203', '00000000-0000-7000-8000-000000000104', '00000000-0000-7000-8000-000000000001', 'SECURITY_GUARD',     'active'),
    ('00000000-0000-7000-8000-000000000204', '00000000-0000-7000-8000-000000000105', '00000000-0000-7000-8000-000000000001', 'ACCOUNTANT',         'active'),
    ('00000000-0000-7000-8000-000000000205', '00000000-0000-7000-8000-000000000106', '00000000-0000-7000-8000-000000000001', 'OWNER',              'active'),
    ('00000000-0000-7000-8000-000000000206', '00000000-0000-7000-8000-000000000107', '00000000-0000-7000-8000-000000000001', 'OWNER',              'active'),
    ('00000000-0000-7000-8000-000000000207', '00000000-0000-7000-8000-000000000108', '00000000-0000-7000-8000-000000000001', 'TENANT_RESIDENT',    'active'),
    ('00000000-0000-7000-8000-000000000208', '00000000-0000-7000-8000-000000000109', '00000000-0000-7000-8000-000000000001', 'MAINTENANCE_STAFF',  'active');
