package com.societix.common.internal;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.Locale;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.security.SecurityProperties;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.societix.common.api.ProblemDetail;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Enforces per-client and per-account request-rate limits on the platform's sensitive
 * authentication endpoints and rejects the excess with {@code 429 Too Many Requests}
 * (Req 17.4; design.md "Error Handling" / "Rate limiting"). Non-sensitive endpoints are never
 * throttled by this filter.
 *
 * <h2>Scope — which requests are limited</h2>
 * Only requests under {@code /api/v1/auth/**} (login, MFA, password reset, email verification) are
 * considered. Everything else passes straight through untouched. This is the "sensitive endpoints
 * only" requirement: the ordinary API surface is not rate-limited here.
 *
 * <h2>Keying</h2>
 * <ul>
 *   <li><strong>Per client (IP):</strong> every {@code /api/v1/auth/**} request is counted against
 *       the caller's client IP. The IP is taken from a configured trusted proxy header
 *       ({@code X-Forwarded-For}, first hop) when present — the app sits behind a TLS-terminating
 *       reverse proxy (see {@code SecurityConfig} / {@code forward-headers-strategy}) — otherwise
 *       the socket {@code remoteAddr}. This stops one host from hammering the auth surface.</li>
 *   <li><strong>Per account (email):</strong> {@code POST /api/v1/auth/login} and
 *       {@code POST /api/v1/auth/password-reset/request} are <em>additionally</em> counted against
 *       the submitted {@code email}, so a single account cannot be hammered from many IPs. The body
 *       is read via a {@link ContentCachingRequestWrapper} so the downstream controller can still
 *       read it normally.</li>
 * </ul>
 * The two limits are independent: exceeding <em>either</em> yields a 429.
 *
 * <h2>Relationship to account lockout</h2>
 * This filter is purely about <em>request rate</em> and is evaluated before authentication, so a
 * burst of requests (valid or not) is capped regardless of credentials. It is deliberately distinct
 * from {@code AccountLockoutService}, which counts <em>failed credential attempts</em> and is driven
 * by the login service after authentication is attempted. A rate-limited request is rejected with
 * 429 and never reaches the login service, so it is not double-counted as a failed credential
 * attempt.
 *
 * <h2>429 response shape</h2>
 * Because the filter runs before Spring MVC, it writes the response itself rather than throwing into
 * the {@code @RestControllerAdvice}. It produces the exact same {@code application/problem+json}
 * envelope the {@link GlobalExceptionHandler} would ({@code type}/{@code title}/{@code status}/
 * {@code detail}/{@code instance}/{@code correlationId}) with a short, non-leaking message, plus a
 * {@code Retry-After} header.
 *
 * <h2>Ordering</h2>
 * Runs just after the correlation-id filter and before the Spring Security chain so (a) the 429
 * envelope already carries a correlation id and (b) repeated bad logins are capped before any
 * authentication work happens.
 *
 * <h2>Configuration ({@code societix.security.rate-limit.*})</h2>
 * Limits are configurable with high defaults so ordinary traffic (and the test suite) is not
 * throttled; a dedicated test lowers them. A non-positive {@code max-requests} disables that limit.
 */
@Component
@Order(RateLimitFilter.ORDER)
public class RateLimitFilter extends OncePerRequestFilter {

    /** After the correlation-id filter (HIGHEST_PRECEDENCE), before the security chain (-100). */
    static final int ORDER = SecurityProperties.DEFAULT_FILTER_ORDER - 10;

    private static final String AUTH_PREFIX = "/api/v1/auth/";
    private static final String LOGIN_PATH = "/api/v1/auth/login";
    private static final String PASSWORD_RESET_REQUEST_PATH = "/api/v1/auth/password-reset/request";

    private static final String FORWARDED_FOR_HEADER = "X-Forwarded-For";
    private static final int MAX_EMAIL_KEY_LENGTH = 320;

    private final ObjectMapper objectMapper;
    private final FixedWindowRateLimiter perIpLimiter;
    private final FixedWindowRateLimiter perEmailLimiter;
    private final boolean trustForwardedForHeader;

    /**
     * @param clock                   the time source (injectable for tests)
     * @param objectMapper            used to parse the request body for the submitted email
     * @param ipMaxRequests           per-IP requests permitted per window on {@code /api/v1/auth/**}
     *                                ({@code <= 0} disables the per-IP limit)
     * @param emailMaxRequests        per-email requests permitted per window on login + reset-request
     *                                ({@code <= 0} disables the per-email limit)
     * @param windowSeconds           the rolling window length in seconds
     * @param trustForwardedForHeader whether to derive the client IP from {@code X-Forwarded-For}
     */
    public RateLimitFilter(
            Clock clock,
            ObjectMapper objectMapper,
            @Value("${societix.security.rate-limit.ip-max-requests:600}") int ipMaxRequests,
            @Value("${societix.security.rate-limit.email-max-requests:50}") int emailMaxRequests,
            @Value("${societix.security.rate-limit.window-seconds:60}") long windowSeconds,
            @Value("${societix.security.rate-limit.trust-forwarded-for:true}") boolean trustForwardedForHeader) {
        Duration window = Duration.ofSeconds(windowSeconds <= 0 ? 1 : windowSeconds);
        this.objectMapper = objectMapper;
        this.perIpLimiter = new FixedWindowRateLimiter(clock, ipMaxRequests, window);
        this.perEmailLimiter = new FixedWindowRateLimiter(clock, emailMaxRequests, window);
        this.trustForwardedForHeader = trustForwardedForHeader;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {

        String path = request.getRequestURI();
        if (path == null || !path.startsWith(AUTH_PREFIX)) {
            // Not a sensitive endpoint — never throttle.
            chain.doFilter(request, response);
            return;
        }

        // Per-IP limit applies to the whole auth surface.
        String clientIp = resolveClientIp(request);
        if (perIpLimiter.isEnabled() && !perIpLimiter.tryAcquire("ip:" + clientIp)) {
            writeTooManyRequests(request, response, perIpLimiter.secondsUntilWindowReset());
            return;
        }

        // Per-email limit applies to login + password-reset-request. These are POSTs with a JSON
        // body carrying an email; wrap the request so the body can be read here and again by MVC.
        boolean emailScoped = emailScopedPath(path, request.getMethod());
        if (emailScoped && perEmailLimiter.isEnabled()) {
            // Buffer the body so we can read the submitted email here AND the controller can still
            // read the same bytes downstream.
            CachedBodyHttpServletRequest wrapped = new CachedBodyHttpServletRequest(request);
            String email = extractEmail(wrapped);
            if (email != null && !perEmailLimiter.tryAcquire("email:" + email)) {
                writeTooManyRequests(request, response, perEmailLimiter.secondsUntilWindowReset());
                return;
            }
            chain.doFilter(wrapped, response);
            return;
        }

        chain.doFilter(request, response);
    }

    private static boolean emailScopedPath(String path, String method) {
        if (!"POST".equalsIgnoreCase(method)) {
            return false;
        }
        return LOGIN_PATH.equals(path) || PASSWORD_RESET_REQUEST_PATH.equals(path);
    }

    /**
     * Resolves the client IP: the first hop of {@code X-Forwarded-For} when the proxy header is
     * trusted and present, otherwise the socket remote address. The value is only used as a limiter
     * key — never for authorization.
     */
    private String resolveClientIp(HttpServletRequest request) {
        if (trustForwardedForHeader) {
            String forwarded = request.getHeader(FORWARDED_FOR_HEADER);
            if (StringUtils.hasText(forwarded)) {
                int comma = forwarded.indexOf(',');
                String first = (comma >= 0 ? forwarded.substring(0, comma) : forwarded).trim();
                if (StringUtils.hasText(first)) {
                    return first;
                }
            }
        }
        String remote = request.getRemoteAddr();
        return remote == null ? "unknown" : remote;
    }

    /**
     * Reads the submitted email from the (cached) JSON body, normalized to lower-case so the
     * per-account limit is case-insensitive and matches account lookup. Returns {@code null} when
     * the body is absent/unparseable or carries no usable email — in that case only the per-IP limit
     * applies and the request is allowed to proceed to normal validation.
     */
    private String extractEmail(CachedBodyHttpServletRequest request) {
        try {
            if (!isJson(request.getContentType())) {
                return null;
            }
            byte[] body = request.body();
            if (body.length == 0) {
                return null;
            }
            JsonNode root = objectMapper.readTree(body);
            if (root == null || !root.hasNonNull("email")) {
                return null;
            }
            String email = root.get("email").asText(null);
            if (!StringUtils.hasText(email)) {
                return null;
            }
            email = email.trim().toLowerCase(Locale.ROOT);
            if (email.length() > MAX_EMAIL_KEY_LENGTH) {
                email = email.substring(0, MAX_EMAIL_KEY_LENGTH);
            }
            return email;
        } catch (IOException | RuntimeException parsingFailed) {
            // Malformed body: do not rate-limit by email; let normal validation reject it.
            return null;
        }
    }

    private static boolean isJson(String contentType) {
        if (contentType == null) {
            return false;
        }
        try {
            return MediaType.APPLICATION_JSON.includes(MediaType.parseMediaType(contentType));
        } catch (RuntimeException invalid) {
            return false;
        }
    }

    /**
     * Writes the {@code 429} {@code application/problem+json} envelope directly, mirroring the shape
     * {@link GlobalExceptionHandler} produces for {@code RateLimitExceededException}, plus a
     * {@code Retry-After} header. The message is intentionally generic (Req 17.10).
     */
    private void writeTooManyRequests(
            HttpServletRequest request, HttpServletResponse response, long retryAfterSeconds)
            throws IOException {

        if (response.isCommitted()) {
            return;
        }
        ProblemDetail body = new ProblemDetail(
                ProblemDetail.typeUri("rate-limit"),
                "Too many requests",
                HttpStatus.TOO_MANY_REQUESTS.value(),
                "Too many requests. Please retry later.",
                request.getRequestURI(),
                org.slf4j.MDC.get(ProblemDetail.CORRELATION_ID_MDC_KEY),
                null);

        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(retryAfterSeconds));
        byte[] json = objectMapper.writeValueAsBytes(body);
        response.setContentLength(json.length);
        response.getOutputStream().write(json);
        response.flushBuffer();
    }
}
