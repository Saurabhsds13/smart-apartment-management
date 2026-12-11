package com.societix.perf;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;

/**
 * Opt-in HTTP load test against a RUNNING Societix deployment (task 37.2; Req 20.1, 20.2, 20.6).
 *
 * <p>It is a {@code *IT} class, so Surefire ({@code mvnw test}) never runs it; Failsafe runs it only
 * under {@code -Ddocker.available=true}/{@code -Pintegration-tests}. It additionally skips itself
 * (JUnit assumption) unless {@code -Dperf.baseUrl} is supplied, so it needs neither Docker nor a
 * database in the default build. See {@code backend/perf/README.md} for workloads and exclusions.
 *
 * <p>System properties: {@code perf.baseUrl}, {@code perf.email}, {@code perf.password},
 * {@code perf.societyId} (optional), {@code perf.threads} (default 8), {@code perf.reads} (default 400),
 * {@code perf.writes} (default 100), {@code perf.overloadThreads} (default 64),
 * {@code perf.overloadWrites} (default 300), {@code perf.warmup} (default 30). The login account must
 * be allowed to list and publish announcements (admin role) and must have no MFA challenge.
 */
@Tag("perf")
class HttpLoadPerfIT {

    private static final ObjectMapper JSON = JsonMapper.builder().build();
    private static final String ANNOUNCEMENTS = "/api/v1/announcements";

    private static String base;
    private static HttpClient client;
    private static String csrfHeader;
    private static String csrfToken;

    @BeforeAll
    static void login() throws Exception {
        String url = System.getProperty("perf.baseUrl");
        assumeTrue(url != null && !url.isBlank(), "perf.baseUrl not set; load test skipped");
        base = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
        client = HttpClient.newBuilder()
                .cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL))
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        JsonNode csrf = JSON.readTree(send(HttpRequest.newBuilder(URI.create(base + "/api/v1/auth/csrf")).GET()).body());
        csrfHeader = csrf.get("headerName").asText();
        csrfToken = csrf.get("token").asText();
        String societyId = System.getProperty("perf.societyId");
        var body = JSON.createObjectNode()
                .put("email", System.getProperty("perf.email", ""))
                .put("password", System.getProperty("perf.password", ""));
        if (societyId != null && !societyId.isBlank()) {
            body.put("societyId", societyId);
        }
        HttpResponse<String> res = send(post("/api/v1/auth/login", body.toString()));
        assertThat(res.statusCode()).as("login").isEqualTo(200);
        assertThat(JSON.readTree(res.body()).get("status").asText()).isEqualTo("AUTHENTICATED");
    }

    @Test
    void readAndWriteP95MeetTargetsUnderExpectedLoad() throws Exception {
        int threads = intProp("perf.threads", 8);
        warmUp(intProp("perf.warmup", 30));

        List<Long> readMs = Collections.synchronizedList(new ArrayList<>());
        List<Long> writeMs = Collections.synchronizedList(new ArrayList<>());
        run(threads, intProp("perf.reads", 400), () -> timed(readMs, get(ANNOUNCEMENTS + "?page=0"), 200));
        run(threads, intProp("perf.writes", 100), () -> timed(writeMs, post(ANNOUNCEMENTS, announcement("perf"), true), 201));

        long readP95 = LatencyStats.p95(readMs);
        long writeP95 = LatencyStats.p95(writeMs);
        System.out.printf("PERF read p95=%dms (target <%d) n=%d; write p95=%dms (target <%d) n=%d%n",
                readP95, LatencyStats.READ_P95_TARGET_MS, readMs.size(),
                writeP95, LatencyStats.WRITE_P95_TARGET_MS, writeMs.size());
        assertThat(readP95).as("read p95 ms").isLessThan(LatencyStats.READ_P95_TARGET_MS);
        assertThat(writeP95).as("write p95 ms").isLessThan(LatencyStats.WRITE_P95_TARGET_MS);
    }

    /**
     * Req 20.6: far above expected load the platform may shed (429/503) but must neither crash with
     * other 5xx nor lose any write it acknowledged with 201.
     */
    @Test
    void overloadShedsWithoutLosingAcknowledgedWrites() throws Exception {
        int writes = intProp("perf.overloadWrites", 300);
        Set<String> acknowledged = Collections.synchronizedSet(new HashSet<>());
        AtomicInteger shed = new AtomicInteger();
        AtomicInteger unexpected = new AtomicInteger();
        String marker = "overload-" + System.nanoTime();

        run(intProp("perf.overloadThreads", 64), writes, () -> {
            HttpResponse<String> r = send(post(ANNOUNCEMENTS, announcement(marker), true));
            int s = r.statusCode();
            if (s == 201) {
                acknowledged.add(JSON.readTree(r.body()).get("id").asText());
            } else if (s == 429 || s == 503) {
                shed.incrementAndGet();
            } else {
                unexpected.incrementAndGet();
            }
            return null;
        });

        assertThat(unexpected.get()).as("responses other than 201/429/503").isZero();
        for (String id : acknowledged) {
            assertThat(send(get(ANNOUNCEMENTS + "/" + id)).statusCode()).as("acknowledged write " + id).isEqualTo(200);
        }
        System.out.printf("PERF overload: acknowledged=%d shed=%d%n", acknowledged.size(), shed.get());
    }

    // --- helpers ----------------------------------------------------------

    private static void warmUp(int n) throws Exception {
        for (int i = 0; i < n; i++) {
            send(get(ANNOUNCEMENTS + "?page=0"));
        }
    }

    private static Void timed(List<Long> sink, HttpRequest.Builder req, int expectedStatus) throws Exception {
        long start = System.nanoTime();
        HttpResponse<String> r = send(req);
        long ms = (System.nanoTime() - start) / 1_000_000;
        assertThat(r.statusCode()).isEqualTo(expectedStatus);
        sink.add(ms);
        return null;
    }

    private static void run(int threads, int total, Callable<Void> op) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<Void>> futures = new ArrayList<>();
            for (int i = 0; i < total; i++) {
                futures.add(pool.submit(op));
            }
            for (Future<Void> f : futures) {
                f.get();
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private static String announcement(String marker) {
        return JSON.createObjectNode().put("title", "perf " + marker).put("body", "load test announcement")
                .put("targetType", "SOCIETY").toString();
    }

    private static HttpRequest.Builder get(String path) {
        return HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(30)).GET();
    }

    private static HttpRequest.Builder post(String path, String json) {
        return post(path, json, false);
    }

    private static HttpRequest.Builder post(String path, String json, boolean csrf) {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/json")
                .header(csrfHeader == null ? "X-XSRF-TOKEN" : csrfHeader, String.valueOf(csrfToken))
                .POST(HttpRequest.BodyPublishers.ofString(json));
        return b;
    }

    private static HttpResponse<String> send(HttpRequest.Builder b) throws Exception {
        return client.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static int intProp(String key, int def) {
        return Integer.getInteger(key, def);
    }
}
