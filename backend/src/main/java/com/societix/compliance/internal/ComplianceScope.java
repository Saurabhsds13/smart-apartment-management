package com.societix.compliance.internal;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.societix.authorization.api.Actor;
import com.societix.authorization.api.AuthorizationException;
import com.societix.authorization.api.AuthorizationService;
import com.societix.authorization.api.CurrentActor;
import com.societix.authorization.api.Permission;
import com.societix.common.api.NotFoundException;
import com.societix.tenancy.api.SocietyDirectory;

/**
 * Resolves who may touch the platform-level compliance tables (breach and processor records) and
 * for which Society. These tables have no RLS (a null society is platform-wide), so this check is
 * the isolation boundary: a Society_Admin is pinned to their own Society and can never name
 * another; only a Platform_Admin may act platform-wide or on a named Society.
 */
@Component
class ComplianceScope {

    /** The authorized actor and the Society the operation applies to (null = platform-wide). */
    record Resolved(Actor actor, UUID societyId) {
    }

    private final CurrentActor currentActor;
    private final AuthorizationService authorization;
    private final SocietyDirectory societies;

    ComplianceScope(CurrentActor currentActor, AuthorizationService authorization,
                    SocietyDirectory societies) {
        this.currentActor = currentActor;
        this.authorization = authorization;
        this.societies = societies;
    }

    /** For writes: {@code requestedSocietyId} is honoured only for a Platform_Admin. */
    Resolved forWrite(UUID requestedSocietyId) {
        Actor actor = currentActor.require();
        authorization.checkPermission(actor, Permission.PRIVACY_REQUEST_HANDLE);
        if (actor.platformAdmin()) {
            if (requestedSocietyId != null && societies.findById(requestedSocietyId).isEmpty()) {
                throw new NotFoundException("Society not found.");
            }
            return new Resolved(actor, requestedSocietyId);
        }
        return new Resolved(actor, ownSociety(actor));
    }

    /** For reads: a Platform_Admin sees everything (societyId null); others only their Society. */
    Resolved forRead() {
        Actor actor = currentActor.require();
        authorization.checkPermission(actor, Permission.PRIVACY_REQUEST_HANDLE);
        return new Resolved(actor, actor.platformAdmin() ? null : ownSociety(actor));
    }

    /** Whether a record owned by {@code recordSociety} is within the resolved scope. */
    static boolean visible(Resolved scope, UUID recordSociety) {
        if (scope.actor().platformAdmin()) {
            return true;
        }
        return recordSociety != null && recordSociety.equals(scope.societyId());
    }

    private static UUID ownSociety(Actor actor) {
        return actor.societyId().orElseThrow(AuthorizationException::new);
    }
}