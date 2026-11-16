package com.societix.authorization.api;

/**
 * Resolves the {@link Actor} for the current request from the authenticated server-side session
 * (Req 1.2, BR1). Domain services use it instead of reading the security context themselves.
 */
public interface CurrentActor {

    /**
     * @return the authenticated actor
     * @throws org.springframework.security.core.AuthenticationException if the request is not
     *     authenticated (mapped to 401)
     */
    Actor require();
}
