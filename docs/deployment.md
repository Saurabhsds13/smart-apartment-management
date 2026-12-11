# Deployment and local run

## Environment variables

Every variable is read by `backend/src/main/resources/application.yml`. `.env.example` lists the full local set. Never commit real values (Req 17.5).

| Variable | Required | Purpose |
|---|---|---|
| `SOCIETIX_MFA_ENCRYPTION_KEY` | Yes, all profiles | Encrypts TOTP secrets at rest. Base64 256-bit key: `openssl rand -base64 32`. Rotating it without re-encrypting stored secrets locks MFA users out. |
| `SOCIETIX_FILES_SIGNING_KEY` | Yes in prod | Signs file download links. If blank, the app generates a random key per process, so links break on restart and differ across instances. Use a long random value (`openssl rand -base64 48`). |
| `SOCIETIX_DB_URL` | Yes in prod | JDBC URL, e.g. `jdbc:postgresql://db-host:5432/societix`. |
| `SOCIETIX_DB_USERNAME`, `SOCIETIX_DB_PASSWORD` | Yes in prod | Runtime role. Must be non-superuser and not `BYPASSRLS`, or RLS is silently skipped (see `infra/README.md`). |
| `SOCIETIX_FLYWAY_USERNAME`, `SOCIETIX_FLYWAY_PASSWORD` | Yes in prod | Migration/owner role with DDL rights. Not used to serve traffic. |
| `SOCIETIX_MAIL_HOST` (+ `_PORT`, `_USERNAME`, `_PASSWORD`, `_SMTP_AUTH`, `_SMTP_STARTTLS`, `SOCIETIX_MAIL_FROM`) | Yes in prod (host) | SMTP provider. |
| `SOCIETIX_FILES_STORAGE_DIR` | Recommended | Upload directory, outside any web-served path. Blank uses a temp directory (dev only). Include it in backups. |
| `SOCIETIX_MFA_ENFORCEMENT_ENABLED` | No | Defaults to `true`; `false` under the `local` profile. |
| `SOCIETIX_RATE_LIMIT_*` | No | Rate-limit tuning. `TRUST_FORWARDED_FOR=true` requires a proxy that overwrites `X-Forwarded-For` (`ops/nginx/societix.conf` does). |
| `SOCIETIX_RETENTION_SCHEDULED_ENABLED`, `SOCIETIX_RETENTION_CRON` | No | Retention job switch and schedule (default 03:30 daily). |
| `SPRING_PROFILES_ACTIVE` | Yes | `prod` for deployments (Secure session cookie, restricted actuator). |

The docker-compose file maps a smaller set (`SOCIETIX_MFA_ENCRYPTION_KEY`, DB, mail, storage, session). It does not yet pass `SOCIETIX_FILES_SIGNING_KEY` to the app container; add it under `app.environment` if you need stable download links across restarts.

## Local run for UI review

Docker option (needs Docker):

1. `cp .env.example .env`, then set `SOCIETIX_MFA_ENCRYPTION_KEY` (`openssl rand -base64 32`) and replace the `CHANGE_ME` passwords.
2. `docker compose up --build`.
3. Open the UI at http://localhost:5173. API on http://localhost:8080. Captured email at http://localhost:8025 (MailHog).

The `local` profile relaxes MFA enforcement and the Secure cookie flag. Set `SOCIETIX_MFA_ENFORCEMENT_ENABLED=true` to exercise the MFA flow.

Without Docker you need a local PostgreSQL 16 with the roles from `infra/db-init/01-create-app-role.sh`:

1. Backend: from `backend/`, set the variables above (`SOCIETIX_DB_URL`, `SOCIETIX_DB_USERNAME`, `SOCIETIX_DB_PASSWORD`, `SOCIETIX_FLYWAY_USERNAME`, `SOCIETIX_FLYWAY_PASSWORD`, `SOCIETIX_MFA_ENCRYPTION_KEY`) and run `./mvnw spring-boot:run -Dspring-boot.run.profiles=local`.
2. Frontend: from `frontend/`, `npm install`, then `VITE_BACKEND_ORIGIN=http://localhost:8080 npm run dev`.

### Demo data (local profile only)

The `local` profile also loads `backend/src/main/resources/db/devdata` (Flyway versions V1000+): one active society ("Sunrise Heights"), a platform admin, admins, residents, buildings, flats, a charge rule, a facility, and sample announcements, maintenance requests and visitors. The default and `prod` profiles list only `db/migration`, so the seed never runs there. Password for every demo user: `Societix#Demo2024`. Sign in with `society.admin@societix.demo` or `platform.admin@societix.demo`. The full account list, run steps and reset instructions are in `docs/dev-demo.md`.

## Production layout

- Backend jar (`./mvnw package`) runs with `SPRING_PROFILES_ACTIVE=prod`, bound to `127.0.0.1:8080`.
- Frontend: `npm run build` in `frontend/`; serve `dist/` as static files.
- TLS: `ops/nginx/societix.conf` terminates TLS (TLS 1.2+, HSTS), redirects HTTP, proxies `/api/`, serves the SPA, and hides actuator and Swagger. Replace `server_name` and certificate paths.
- Single primary region suitable for the Indian market (Req A3).
- Backups: see `docs/backup-restore.md`. Releases and rollback: see `docs/release-rollback.md`.

## Tests: integration (`*IT`) classes

`backend/pom.xml` has no Failsafe plugin in its default build, and Surefire does not pick up `*IT` classes. As a result, `mvn verify` and `mvn test` do not run them (the Testcontainers/PostgreSQL tests such as `RlsEnforcementIT` and `FlywayMigrationIT`).

The pom now has an `integration-tests` profile that adds Failsafe for `**/*IT.java`. It activates only when you pass `-Ddocker.available=true` (or `-Pintegration-tests`), so it never runs on machines without Docker:

```
./mvnw verify -Ddocker.available=true
```

The default `./mvnw -o -DforkCount=0 test` is unchanged. CI jobs with a Docker daemon should use the flag above. Without it, `*IT` coverage (RLS, migrations, concurrency) is not exercised.
