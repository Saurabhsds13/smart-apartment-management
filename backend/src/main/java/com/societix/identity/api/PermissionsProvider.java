package com.societix.identity.api;

import java.util.Set;

/**
 * Computes the permission names an actor holds, for the session response the SPA uses to decide
 * which navigation and actions to render (Req 17.1: UX only; the server still authorizes every
 * operation).
 *
 * <p>Declared here and implemented by the authorization module (which owns the Permission Matrix)
 * so that identity does not depend on authorization; authorization already depends on identity.
 */
public interface PermissionsProvider {

    Set<String> permissionsFor(Set<MembershipRole> roles, boolean platformAdmin);
}
