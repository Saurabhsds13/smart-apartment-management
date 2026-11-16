package com.societix.tenancy.api;

import java.util.Optional;
import java.util.UUID;

/**
 * The tenant-relevant view of an authenticated principal (Req 1.2, BR1).
 *
 * <p>The identity module's session principal implements this interface so the tenancy module can
 * derive the request's {@link TenantContext} from the authenticated session <em>without</em>
 * depending on the identity module (which itself depends on tenancy; a direct reference would be a
 * module cycle). Values come only from the server-side session established at sign-in, never from
 * the request.
 */
public interface TenantPrincipal {

    /** The single Society this session is scoped to; empty for a platform-scope actor. */
    Optional<UUID> owningSocietyId();

    /** Whether the actor is a Platform_Admin acting at platform scope (Req 1.14, 3.5). */
    boolean isPlatformAdmin();
}
