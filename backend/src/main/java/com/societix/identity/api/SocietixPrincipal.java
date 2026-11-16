package com.societix.identity.api;

import java.io.Serial;
import java.io.Serializable;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.societix.tenancy.api.TenantPrincipal;

/**
 * The authenticated session principal, established once at sign-in from the user's verified
 * account and memberships and stored in the server-side session (ADR-3; Req 1.2, 2.1, BR1).
 *
 * <p>It carries the user's identity, the ONE Society the session is scoped to (A2), and the roles
 * held there. Every downstream authorization and tenant-scoping decision reads these server-derived
 * values; nothing here can be supplied or altered by the client.
 *
 * @param userId        the account id
 * @param email         the login email
 * @param displayName   the user's full name
 * @param societyId     the Society this session is scoped to, or {@code null} for a platform admin
 * @param roles         roles held in that Society (empty for a platform admin)
 * @param platformAdmin whether the user signed in as a Platform_Admin
 */
public record SocietixPrincipal(
        UUID userId,
        String email,
        String displayName,
        UUID societyId,
        Set<MembershipRole> roles,
        boolean platformAdmin) implements TenantPrincipal, Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    public SocietixPrincipal {
        roles = roles == null ? Set.of() : Set.copyOf(roles);
    }

    @Override
    public Optional<UUID> owningSocietyId() {
        return Optional.ofNullable(societyId);
    }

    @Override
    public boolean isPlatformAdmin() {
        return platformAdmin;
    }

    /** Never expose anything sensitive if the principal is logged or rendered. */
    @Override
    public String toString() {
        return "SocietixPrincipal[userId=" + userId + "]";
    }
}
