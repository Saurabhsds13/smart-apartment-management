package com.societix.identity.internal;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.societix.identity.api.EmailVerificationService;
import com.societix.identity.api.MfaEnrollment;
import com.societix.identity.api.MfaService;
import com.societix.identity.api.PasswordResetService;
import com.societix.identity.api.PermissionsProvider;
import com.societix.identity.api.SocietixPrincipal;
import com.societix.tenancy.api.SocietyDirectory;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Authentication endpoints for the same-origin SPA (ADR-3; Req 2.1, 2.5, 2.6, 2.14, 2.15, 24).
 * Logout is handled by the security chain at {@code POST /api/v1/auth/logout}.
 */
@RestController
@RequestMapping("/api/v1/auth")
class AuthController {

    private final LoginService loginService;
    private final PermissionsProvider permissionsProvider;
    private final SocietyDirectory societyDirectory;
    private final MfaService mfaService;
    private final PasswordResetService passwordResetService;
    private final EmailVerificationService emailVerificationService;
    private final SecurityContextRepository securityContextRepository =
            new HttpSessionSecurityContextRepository();

    AuthController(
            LoginService loginService,
            PermissionsProvider permissionsProvider,
            SocietyDirectory societyDirectory,
            MfaService mfaService,
            PasswordResetService passwordResetService,
            EmailVerificationService emailVerificationService) {
        this.loginService = loginService;
        this.permissionsProvider = permissionsProvider;
        this.societyDirectory = societyDirectory;
        this.mfaService = mfaService;
        this.passwordResetService = passwordResetService;
        this.emailVerificationService = emailVerificationService;
    }

    // --- DTOs -------------------------------------------------------------

    record LoginRequest(
            @NotBlank @Size(max = 320) String email,
            @NotBlank @Size(max = 128) String password,
            @Size(max = 32) String mfaCode,
            UUID societyId) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record LoginResponse(String status, SessionView session) {
    }

    record UserView(UUID id, String displayName, String email) {
    }

    record SocietyView(UUID id, String name) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record SessionView(
            UserView user,
            List<String> roles,
            List<String> permissions,
            SocietyView society,
            boolean platformAdmin,
            boolean mfaEnrollmentRequired) {
    }

    record CsrfView(String headerName, String token) {
    }

    record CodeRequest(@NotBlank @Size(max = 32) String code) {
    }

    record EmailRequest(@NotBlank @Size(max = 320) String email) {
    }

    record ResetCompleteRequest(@NotBlank String token, @NotBlank @Size(max = 128) String newPassword) {
    }

    record TokenRequest(@NotBlank String token) {
    }

    // --- Endpoints --------------------------------------------------------

    /** Materializes the XSRF-TOKEN cookie the SPA echoes on unsafe requests. */
    @GetMapping("/csrf")
    CsrfView csrf(CsrfToken token) {
        return new CsrfView(token.getHeaderName(), token.getToken());
    }

    @PostMapping("/login")
    LoginResponse login(
            @Valid @RequestBody LoginRequest body,
            HttpServletRequest request,
            HttpServletResponse response) {
        LoginService.Result result = loginService.authenticate(
                body.email(), body.password(), body.mfaCode(), body.societyId());
        if (result.outcome() == LoginService.Outcome.MFA_REQUIRED) {
            return new LoginResponse("MFA_REQUIRED", null);
        }
        establishSession(result.principal(), result.mfaEnrollmentRequired(), request, response);
        return new LoginResponse("AUTHENTICATED", sessionView(result.principal(), request.getSession(false)));
    }

    @GetMapping("/session")
    SessionView session(@AuthenticationPrincipal SocietixPrincipal principal, HttpServletRequest request) {
        return sessionView(principal, request.getSession(false));
    }

    /** Starts (or restarts) TOTP enrollment; the secret and recovery codes are shown once. */
    @PostMapping("/mfa/enrollment")
    MfaEnrollment beginMfaEnrollment(@AuthenticationPrincipal SocietixPrincipal principal) {
        return mfaService.beginEnrollment(principal.userId(), principal.email());
    }

    @PostMapping("/mfa/enrollment/confirm")
    SessionView confirmMfaEnrollment(
            @AuthenticationPrincipal SocietixPrincipal principal,
            @Valid @RequestBody CodeRequest body,
            HttpServletRequest request) {
        if (!mfaService.confirmEnrollment(principal.userId(), body.code())) {
            throw new com.societix.common.api.ValidationException(
                    "code", "invalid", "That code is not valid. Check your authenticator app and try again.");
        }
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.removeAttribute(MfaEnrollmentGateFilter.ENROLLMENT_PENDING_ATTR);
        }
        return sessionView(principal, session);
    }

    @PostMapping("/password-reset/request")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void requestPasswordReset(@Valid @RequestBody EmailRequest body) {
        passwordResetService.requestReset(body.email()); // always 202: no account enumeration
    }

    @PostMapping("/password-reset/complete")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void completePasswordReset(@Valid @RequestBody ResetCompleteRequest body) {
        passwordResetService.completeReset(body.token(), body.newPassword());
    }

    @PostMapping("/email-verification/request")
    @ResponseStatus(HttpStatus.ACCEPTED)
    void requestEmailVerification(@AuthenticationPrincipal SocietixPrincipal principal) {
        emailVerificationService.requestVerification(principal.email());
    }

    @PostMapping("/email-verification/confirm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void confirmEmailVerification(@Valid @RequestBody TokenRequest body) {
        emailVerificationService.confirmVerification(body.token());
    }

    // --- Helpers ----------------------------------------------------------

    private void establishSession(
            SocietixPrincipal principal, boolean enrollmentPending,
            HttpServletRequest request, HttpServletResponse response) {
        // Session fixation protection: a pre-existing session gets a new id at sign-in.
        if (request.getSession(false) != null) {
            request.changeSessionId();
        }
        HttpSession session = request.getSession(true);

        List<SimpleGrantedAuthority> authorities = new java.util.ArrayList<>();
        principal.roles().forEach(r -> authorities.add(new SimpleGrantedAuthority("ROLE_" + r.name())));
        if (principal.platformAdmin()) {
            authorities.add(new SimpleGrantedAuthority("ROLE_PLATFORM_ADMIN"));
        }
        UsernamePasswordAuthenticationToken authentication =
                UsernamePasswordAuthenticationToken.authenticated(principal, null, authorities);
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        securityContextRepository.saveContext(context, request, response);

        if (enrollmentPending) {
            session.setAttribute(MfaEnrollmentGateFilter.ENROLLMENT_PENDING_ATTR, Boolean.TRUE);
        } else {
            session.removeAttribute(MfaEnrollmentGateFilter.ENROLLMENT_PENDING_ATTR);
        }
    }

    private SessionView sessionView(SocietixPrincipal principal, HttpSession session) {
        SocietyView society = principal.societyId() == null
                ? null
                : societyDirectory.findById(principal.societyId())
                        .map(s -> new SocietyView(s.id(), s.name()))
                        .orElse(null);
        Set<String> permissions = permissionsProvider.permissionsFor(principal.roles(), principal.platformAdmin());
        boolean pending = session != null
                && Boolean.TRUE.equals(session.getAttribute(MfaEnrollmentGateFilter.ENROLLMENT_PENDING_ATTR));
        List<String> roles = new java.util.ArrayList<>(principal.roles().stream().map(Enum::name).sorted().toList());
        if (principal.platformAdmin()) {
            roles.add("PLATFORM_ADMIN");
        }
        return new SessionView(
                new UserView(principal.userId(), principal.displayName(), principal.email()),
                roles,
                permissions.stream().sorted().toList(),
                society,
                principal.platformAdmin(),
                pending);
    }
}
