package com.societix.identity.internal;

import java.io.IOException;

import org.springframework.boot.autoconfigure.security.SecurityProperties;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

/**
 * Restricts a privileged session that has not completed MFA enrollment to the {@code /auth/**}
 * endpoints (enroll, confirm, session, logout), so a privileged sign-in without a completed second
 * factor cannot perform any other operation (Req 24.2, 24.9).
 */
@Component
@Order(SecurityProperties.DEFAULT_FILTER_ORDER + 7)
public class MfaEnrollmentGateFilter extends OncePerRequestFilter {

    /** Session attribute set at sign-in when MFA enrollment is still outstanding. */
    public static final String ENROLLMENT_PENDING_ATTR = "societix.mfaEnrollmentPending";

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        HttpSession session = request.getSession(false);
        String path = request.getRequestURI();
        boolean pending = session != null
                && Boolean.TRUE.equals(session.getAttribute(ENROLLMENT_PENDING_ATTR));
        if (pending && path.startsWith("/api/v1/") && !path.startsWith("/api/v1/auth/")) {
            response.sendError(HttpStatus.FORBIDDEN.value());
            return;
        }
        chain.doFilter(request, response);
    }
}
