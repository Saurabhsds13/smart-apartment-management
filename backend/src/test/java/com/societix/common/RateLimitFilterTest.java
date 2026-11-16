package com.societix.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.societix.common.internal.RateLimitFilter;

import jakarta.servlet.ServletException;

/**
 * Focused unit tests for {@link RateLimitFilter} (Req 17.4; design.md "Rate limiting").
 *
 * <p>The filter is driven directly with Spring's mock servlet request/response and a
 * {@link MutableClock}, so the window-reset behaviour is asserted deterministically without
 * sleeping. The suite proves the contract the platform relies on:
 * <ul>
 *   <li>requests under the per-IP limit pass through;</li>
 *   <li>exceeding the per-IP limit on {@code /api/v1/auth/login} returns a 429 problem+json;</li>
 *   <li>the window resets after the configured duration (advance the clock);</li>
 *   <li>the per-email limit triggers a 429 across <em>different</em> IPs for the same email;</li>
 *   <li>non-sensitive endpoints are never throttled;</li>
 *   <li>the limiter is thread-safe under concurrent acquires (smoke test).</li>
 * </ul>
 */
@DisplayName("RateLimitFilter")
class RateLimitFilterTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String LOGIN = "/api/v1/auth/login";
    private static final String RESET_REQUEST = "/api/v1/auth/password-reset/request";

    /** A clock whose instant can be advanced by tests to roll the limiter window. */
    private static final class MutableClock extends Clock {
        private Instant now;

        private MutableClock(Instant start) {
            this.now = start;
        }

        private void advance(Duration by) {
            now = now.plus(by);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private RateLimitFilter filter(MutableClock clock, int ipMax, int emailMax, long windowSeconds) {
        return new RateLimitFilter(clock, MAPPER, ipMax, emailMax, windowSeconds, true);
    }

    private MockHttpServletRequest loginRequest(String ip, String email) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", LOGIN);
        request.setRemoteAddr(ip);
        request.setContentType(MediaType.APPLICATION_JSON_VALUE);
        if (email != null) {
            request.setContent(("{\"email\":\"" + email + "\",\"password\":\"pw\"}")
                    .getBytes(StandardCharsets.UTF_8));
        }
        return request;
    }

    @Test
    @DisplayName("requests under the per-IP limit pass through to the chain")
    void underLimitPassesThrough() throws ServletException, IOException {
        MutableClock clock = new MutableClock(Instant.parse("2024-01-01T00:00:00Z"));
        RateLimitFilter filter = filter(clock, 5, 1000, 60);

        for (int i = 0; i < 5; i++) {
            MockHttpServletResponse response = new MockHttpServletResponse();
            MockFilterChain chain = new MockFilterChain();
            filter.doFilter(loginRequest("10.0.0.1", "a@b.com"), response, chain);
            assertThat(chain.getRequest()).as("chain invoked on request %d", i).isNotNull();
            assertThat(response.getStatus()).isEqualTo(HttpStatus.OK.value());
        }
    }

    @Test
    @DisplayName("exceeding the per-IP limit on login returns 429 with a problem+json body")
    void exceedingPerIpLimitReturns429() throws ServletException, IOException {
        MutableClock clock = new MutableClock(Instant.parse("2024-01-01T00:00:00Z"));
        RateLimitFilter filter = filter(clock, 3, 1000, 60);

        for (int i = 0; i < 3; i++) {
            MockFilterChain chain = new MockFilterChain();
            filter.doFilter(loginRequest("10.0.0.2", "a@b.com"), new MockHttpServletResponse(), chain);
            assertThat(chain.getRequest()).isNotNull();
        }

        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain blocked = new MockFilterChain();
        filter.doFilter(loginRequest("10.0.0.2", "a@b.com"), response, blocked);

        assertThat(blocked.getRequest()).as("blocked request never reaches the chain").isNull();
        assertThat(response.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS.value());
        assertThat(response.getContentType()).startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        assertThat(response.getHeader(HttpHeaders.RETRY_AFTER)).isNotNull();

        JsonNode body = MAPPER.readTree(response.getContentAsString());
        assertThat(body.get("status").asInt()).isEqualTo(429);
        assertThat(body.get("title").asText()).isEqualTo("Too many requests");
        assertThat(body.get("type").asText()).isEqualTo("https://societix.app/errors/rate-limit");
        assertThat(body.get("instance").asText()).isEqualTo(LOGIN);
    }

    @Test
    @DisplayName("the window resets after the configured duration, allowing requests again")
    void windowResetsAfterDuration() throws ServletException, IOException {
        MutableClock clock = new MutableClock(Instant.parse("2024-01-01T00:00:00Z"));
        RateLimitFilter filter = filter(clock, 2, 1000, 60);

        // Exhaust the per-IP limit in the first window.
        for (int i = 0; i < 2; i++) {
            filter.doFilter(loginRequest("10.0.0.3", "a@b.com"), new MockHttpServletResponse(),
                    new MockFilterChain());
        }
        MockHttpServletResponse blocked = new MockHttpServletResponse();
        filter.doFilter(loginRequest("10.0.0.3", "a@b.com"), blocked, new MockFilterChain());
        assertThat(blocked.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS.value());

        // Advance beyond the window — the counter must reset and the request pass again.
        clock.advance(Duration.ofSeconds(61));
        MockHttpServletResponse afterReset = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(loginRequest("10.0.0.3", "a@b.com"), afterReset, chain);

        assertThat(chain.getRequest()).isNotNull();
        assertThat(afterReset.getStatus()).isEqualTo(HttpStatus.OK.value());
    }

    @Test
    @DisplayName("per-email limit triggers a 429 across different IPs for the same email")
    void perEmailLimitSpansIps() throws ServletException, IOException {
        MutableClock clock = new MutableClock(Instant.parse("2024-01-01T00:00:00Z"));
        // Per-IP limit is generous; the per-email limit (2) is what bites across IPs.
        RateLimitFilter filter = filter(clock, 1000, 2, 60);

        filter.doFilter(loginRequest("10.0.0.10", "victim@b.com"), new MockHttpServletResponse(),
                new MockFilterChain());
        filter.doFilter(loginRequest("10.0.0.11", "victim@b.com"), new MockHttpServletResponse(),
                new MockFilterChain());

        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain blocked = new MockFilterChain();
        // Third attempt for the same email from yet another IP must be blocked.
        filter.doFilter(loginRequest("10.0.0.12", "victim@b.com"), response, blocked);

        assertThat(blocked.getRequest()).isNull();
        assertThat(response.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS.value());
    }

    @Test
    @DisplayName("per-email limit is applied to password-reset/request too")
    void perEmailLimitAppliesToPasswordReset() throws ServletException, IOException {
        MutableClock clock = new MutableClock(Instant.parse("2024-01-01T00:00:00Z"));
        RateLimitFilter filter = filter(clock, 1000, 1, 60);

        MockHttpServletRequest first = new MockHttpServletRequest("POST", RESET_REQUEST);
        first.setRemoteAddr("10.0.0.20");
        first.setContentType(MediaType.APPLICATION_JSON_VALUE);
        first.setContent("{\"email\":\"reset@b.com\"}".getBytes(StandardCharsets.UTF_8));
        filter.doFilter(first, new MockHttpServletResponse(), new MockFilterChain());

        MockHttpServletRequest second = new MockHttpServletRequest("POST", RESET_REQUEST);
        second.setRemoteAddr("10.0.0.21");
        second.setContentType(MediaType.APPLICATION_JSON_VALUE);
        second.setContent("{\"email\":\"reset@b.com\"}".getBytes(StandardCharsets.UTF_8));
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain blocked = new MockFilterChain();
        filter.doFilter(second, response, blocked);

        assertThat(blocked.getRequest()).isNull();
        assertThat(response.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS.value());
    }

    @Test
    @DisplayName("email case/whitespace is normalized so the per-account limit cannot be bypassed")
    void emailKeyIsNormalized() throws ServletException, IOException {
        MutableClock clock = new MutableClock(Instant.parse("2024-01-01T00:00:00Z"));
        RateLimitFilter filter = filter(clock, 1000, 1, 60);

        filter.doFilter(loginRequest("10.0.0.30", "  USER@B.com "), new MockHttpServletResponse(),
                new MockFilterChain());

        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain blocked = new MockFilterChain();
        filter.doFilter(loginRequest("10.0.0.31", "user@b.com"), response, blocked);

        assertThat(blocked.getRequest()).isNull();
        assertThat(response.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS.value());
    }

    @Test
    @DisplayName("the cached request body is still readable by the downstream chain")
    void bodyIsReadableDownstream() throws ServletException, IOException {
        MutableClock clock = new MutableClock(Instant.parse("2024-01-01T00:00:00Z"));
        RateLimitFilter filter = filter(clock, 1000, 1000, 60);

        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicInteger seenBodyLength = new AtomicInteger(-1);
        MockFilterChain chain = new MockFilterChain() {
            @Override
            public void doFilter(jakarta.servlet.ServletRequest req, jakarta.servlet.ServletResponse res)
                    throws IOException, ServletException {
                byte[] body = req.getInputStream().readAllBytes();
                seenBodyLength.set(body.length);
                super.doFilter(req, res);
            }
        };
        filter.doFilter(loginRequest("10.0.0.40", "a@b.com"), response, chain);

        assertThat(seenBodyLength.get()).isGreaterThan(0);
    }

    @Test
    @DisplayName("non-sensitive endpoints are never throttled")
    void nonSensitiveEndpointsNotThrottled() throws ServletException, IOException {
        MutableClock clock = new MutableClock(Instant.parse("2024-01-01T00:00:00Z"));
        // Very low limits — but they must not apply to a non-auth path.
        RateLimitFilter filter = filter(clock, 1, 1, 60);

        for (int i = 0; i < 20; i++) {
            MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/invoices");
            request.setRemoteAddr("10.0.0.50");
            MockHttpServletResponse response = new MockHttpServletResponse();
            MockFilterChain chain = new MockFilterChain();
            filter.doFilter(request, response, chain);
            assertThat(chain.getRequest()).isNotNull();
            assertThat(response.getStatus()).isEqualTo(HttpStatus.OK.value());
        }
    }

    @Test
    @DisplayName("concurrent acquires for one key never permit more than the limit (thread-safety)")
    void concurrentAcquiresAreThreadSafe() throws InterruptedException {
        MutableClock clock = new MutableClock(Instant.parse("2024-01-01T00:00:00Z"));
        int limit = 50;
        RateLimitFilter filter = filter(clock, limit, 1000, 60);

        int threads = 16;
        int perThread = 20; // 320 attempts total against a limit of 50
        AtomicInteger passed = new AtomicInteger();
        Thread[] workers = new Thread[threads];
        for (int t = 0; t < threads; t++) {
            workers[t] = new Thread(() -> {
                for (int i = 0; i < perThread; i++) {
                    MockHttpServletResponse response = new MockHttpServletResponse();
                    MockFilterChain chain = new MockFilterChain();
                    try {
                        filter.doFilter(loginRequest("10.0.0.99", null), response, chain);
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                    if (chain.getRequest() != null) {
                        passed.incrementAndGet();
                    }
                }
            });
        }
        for (Thread w : workers) {
            w.start();
        }
        for (Thread w : workers) {
            w.join();
        }

        // Never more than the limit are allowed through in the single window.
        assertThat(passed.get()).isEqualTo(limit);
    }
}
