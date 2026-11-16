package com.societix.authorization.internal;

import java.util.Optional;
import java.util.Set;

import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import com.societix.authorization.api.Actor;
import com.societix.authorization.api.CurrentActor;
import com.societix.identity.api.SocietixPrincipal;

/**
 * {@link CurrentActor} built from the {@link SocietixPrincipal} stored in the session at sign-in.
 * Flat associations are not part of the session yet; FLAT-scoped object checks therefore see no
 * flats until the resident module supplies them (task 16.x), which fails closed.
 */
@Component
class SessionCurrentActor implements CurrentActor {

    @Override
    public Actor require() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null
                || !authentication.isAuthenticated()
                || !(authentication.getPrincipal() instanceof SocietixPrincipal principal)) {
            throw new AuthenticationCredentialsNotFoundException("Authentication required");
        }
        return new Actor(
                principal.userId(),
                principal.roles(),
                Optional.ofNullable(principal.societyId()),
                Set.of(),
                principal.platformAdmin());
    }
}
