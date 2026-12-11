# Observability (Req 21.2, 21.3)

- `grafana/societix-overview.json`: dashboard for request rate, 5xx ratio, status outcomes, read/write latency percentiles (p95 targets: read 300ms, write 500ms), and slowest endpoints. Import into Grafana with a Prometheus datasource. The logs panel needs a Loki-style datasource (variable `logs_datasource`) and a text variable `correlation_id`; adapt the query for your log backend (ElasticSearch/OpenSearch).
- `prometheus/alerts.yml`: alert rules for error ratio, latency vs. targets, and scrape-down. Scrape job name is expected to be `societix-backend`.

## Metrics source
The backend exposes `/actuator/prometheus` (authenticated in prod, see `SecurityConfig`). `http.server.requests` publishes histogram buckets, p50/p95/p99 and SLO buckets (100ms, 300ms, 500ms, 1s); every meter carries `application=societix-backend` (`management.metrics` in `application.yml`). URI tags use route templates, never raw paths, so ids do not enter metric labels.

## Correlation-id trace linking
Each request gets an `X-Correlation-Id` (inbound value kept, else a UUID). It is echoed in the response header, placed in the error envelope's `correlationId`, and written to every JSON log line as `correlationId` (with `societyId`). To trace a request: take the id from the response or error envelope, then filter logs by `correlationId`. Only these two non-sensitive ids are added to logs; metrics and logs must never carry PII (names, emails, phones, tokens).
