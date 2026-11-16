-- =============================================================================
-- V9__auth_support.sql - sign-in support
-- =============================================================================
--
-- 1. users.platform_admin
--    Platform admins hold no society membership (Req 1.14, 3.5), so the flag lives on the
--    platform-level account. Defaults to false; set only by an operator.
--
-- 2. membership_self_read policy on user_society_memberships
--    Sign-in must read the signing-in user's memberships BEFORE any society is resolved, but
--    the tenant_isolation policy (V5) hides every row until app.current_society is set. The
--    sign-in transaction therefore sets the per-transaction GUC app.current_user (via
--    set_config(..., true)) after the password has been verified, and this additional
--    permissive SELECT policy exposes exactly that user's own membership rows. Policies are
--    OR-combined, so ordinary tenant-scoped access is unchanged, and writes still require
--    tenant_isolation's WITH CHECK. An unset GUC yields NULL -> no rows (fail-closed).
-- =============================================================================

ALTER TABLE users
    ADD COLUMN platform_admin BOOLEAN NOT NULL DEFAULT false;

COMMENT ON COLUMN users.platform_admin IS
    'Platform_Admin account (platform scope, no society membership; Req 1.14, 3.5).';

CREATE POLICY membership_self_read ON user_society_memberships
    FOR SELECT
    USING (user_id = current_setting('app.current_user', true)::uuid);

COMMENT ON POLICY membership_self_read ON user_society_memberships IS
    'Sign-in only: a user may read their OWN memberships when app.current_user is set for the '
    'transaction after password verification. Unset GUC => no rows.';
