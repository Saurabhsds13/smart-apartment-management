# Performance validation (task 37.2; Req 20.1, 20.2, 20.4, 20.6)

Targets (RD1, engineering objectives, not guarantees): ordinary read API p95 < 300 ms, ordinary write API p95 < 500 ms.

## Test assets

| Class (`src/test/java/com/societix/perf`) | Runs in `mvnw test`? | Purpose |
|---|---|---|
| `LatencyStatsTest` | yes | Unit/property tests of the nearest-rank p95 helper |
| `HttpLoadPerfIT` (`@Tag("perf")`) | no | HTTP load test against a running deployment |

`HttpLoadPerfIT` is a `*IT` class: Surefire ignores it. Failsafe runs it only with `-Ddocker.available=true` or `-Pintegration-tests`, and it skips itself unless `-Dperf.baseUrl` is set. It does not start Postgres or Docker; point it at an already running, production-like stack.

## Running

```
./mvnw verify -Pintegration-tests -Dit.test=HttpLoadPerfIT -Dperf.baseUrl=https://staging.example \
  -Dperf.email=admin@example -Dperf.password=... [-Dperf.societyId=<uuid>] \
  [-Dperf.threads=8 -Dperf.reads=400 -Dperf.writes=100 -Dperf.overloadThreads=64 -Dperf.overloadWrites=300]
```

The account needs an admin role (to publish announcements) and no MFA challenge. Use a throwaway Society: the test publishes announcements.

## Workloads

- **Read:** `GET /api/v1/announcements?page=0` (tenant-scoped, paginated list), 8 concurrent clients, 400 requests after 30 warm-up requests.
- **Write:** `POST /api/v1/announcements` (insert, audit record, notification fan-out trigger), 8 concurrent clients, 100 requests.
- **Overload (Req 20.6):** 64 concurrent clients, 300 writes. Passes when every response is 201, 429 or 503 (no other 5xx), and every id acknowledged with 201 is readable afterwards (no committed data lost).

## Exclusions

Not counted toward p95 targets: warm-up requests, login/CSRF, file upload/download, report/export endpoints, bulk operations (invoice generation is governed by Req 20.3, not 20.1/20.2), authentication endpoints (rate limited by design, Req 17.4), and network latency between the load generator and the system when the generator is not co-located.

## Not covered here

- Req 20.3 bulk throughput (1,000 invoices in 60 s) and Req 20.4 availability (99.9% monthly) are production monitoring objectives, not measured by this test.
- Results depend on the target's provisioning; record `PERF ...` lines from the test output with the environment description when reporting.
