# Societix - Smart Apartment Management Platform

Societix is a multi-tenant SaaS platform for running residential societies (apartment complexes) in India. One deployment serves many societies, and each society's data is isolated from the others.

## Features

| Area | What it does |
|---|---|
| Society and property | Buildings, flats, CSV import of flats and residents, setup checklist |
| Residents | Owners, tenants and family members linked to flats |
| Communication | Announcements (society-wide or per building), notifications |
| Maintenance | Requests with assignment, status tracking and file attachments |
| Billing | Charge rules, invoice runs, collection status |
| Payments | Manual payment recording, receipts, credits, refunds, append-only ledger |
| Visitors | Entry and exit log, resident approval or denial |
| Facilities | Facility setup and bookings with overlap protection |
| Reports | Financial, maintenance, visitor and booking reports with CSV export |
| Platform admin | Society onboarding, suspend and reactivate, audited drill-down |
| Privacy | Consent, data-principal requests, grievances, breach and processor records, tenant termination |
| Security | Session login with MFA, role-based permissions, rate limiting, audit log |

Payments are recorded by hand. Societix does not collect money online.

## Architecture

Societix is a modular monolith.

- **Backend:** Spring Boot 3.4 on Java 21, one package per module (`com.societix.<module>`). Each module exposes an `api` package and keeps entities and repositories in `internal`. ArchUnit tests enforce the boundaries. PostgreSQL with Flyway migrations.
- **Frontend:** Vite, React and strict TypeScript. It is served same-origin with the backend and uses the session cookie with CSRF protection.
- **Tenancy:** the society is always resolved on the server from the session. A Hibernate filter and PostgreSQL row-level security both enforce it.
- **Auth:** server-side sessions (`SOCIETIXSESSION` cookie, `X-XSRF-TOKEN` header), not JWT.

## Repository layout

```
smart-apartment-management/
  backend/            Spring Boot app (Maven)
  frontend/           React SPA, Vitest unit tests, Playwright e2e
  infra/              reverse proxy, observability, database role setup
  ops/                backup, restore and nginx config
  docs/               guides, runbooks, limitations register
  scripts/            helper scripts
  docker-compose.yml  postgres, app, frontend, mailhog
  .env.example        every environment variable
  .kiro/specs/societix-platform/   requirements, design, tasks
```

## Quick start with demo data

Prerequisites: JDK 21, Node.js LTS, and either Docker or a local PostgreSQL 16.

1. Copy `.env.example` to `.env`. Set `SOCIETIX_MFA_ENCRYPTION_KEY` (the app will not start without it). Generate one with `openssl rand -base64 32`.
2. Start everything: `docker compose up`.
   Without Docker, start PostgreSQL yourself (roles in `infra/db-init/01-create-app-role.sh`), then:
   ```
   cd backend
   ./mvnw spring-boot:run -Dspring-boot.run.profiles=local
   cd ../frontend
   npm install
   npm run dev
   ```
3. Open http://localhost:5173 and sign in.

| URL | Service |
|---|---|
| http://localhost:5173 | Web app |
| http://localhost:8080 | Backend API |
| http://localhost:8025 | MailHog inbox (password-reset emails) |

The `local` profile loads demo data and turns MFA enforcement off. Every demo account uses the password `Societix#Demo2024`.

| Email | Role |
|---|---|
| platform.admin@societix.demo | Platform admin |
| society.admin@societix.demo | Society admin |
| facility.manager@societix.demo | Facility manager |
| accountant@societix.demo | Accountant |
| guard@societix.demo | Security guard |
| owner@societix.demo | Owner of A-101 |
| owner2@societix.demo | Owner of A-102 |
| tenant@societix.demo | Tenant of A-102 |
| maintenance@societix.demo | Maintenance staff |

Details and reset steps are in `docs/dev-demo.md`.

## Configuration

Copy `.env.example` for the full list. The ones that matter most:

| Variable | Purpose |
|---|---|
| `SOCIETIX_MFA_ENCRYPTION_KEY` | Encrypts MFA secrets. Required, no default. |
| `SOCIETIX_FILES_SIGNING_KEY` | Signs file download links. Set it in production, otherwise links break on restart. |
| `SOCIETIX_DB_URL`, `SOCIETIX_DB_USERNAME`, `SOCIETIX_DB_PASSWORD` | Database connection (non-superuser runtime role). |
| `SOCIETIX_MAIL_*` | SMTP settings. |
| `SPRING_PROFILES_ACTIVE` | `local` for demo data, `prod` for production. |

## Development commands

| Task | Command |
|---|---|
| Backend tests | `cd backend && ./mvnw test` |
| Backend integration tests (needs Docker) | `cd backend && ./mvnw verify -Ddocker.available=true` |
| Frontend typecheck | `cd frontend && npm run typecheck` |
| Frontend build | `cd frontend && npm run build` |
| Frontend unit tests | `cd frontend && npm test` |
| End-to-end (needs a running stack) | `cd frontend && E2E_BASE_URL=... npm run test:e2e` |

Do not run `clean` while another build is using `backend/target`.

## Documentation

| Document | Audience |
|---|---|
| `docs/admin-guide.md` | Society and platform admins |
| `docs/resident-guide.md` | Residents |
| `docs/roles-and-permissions.md` | Who can do what |
| `docs/deployment.md` | Operators |
| `docs/backup-restore.md`, `docs/release-rollback.md` | Operators |
| `docs/known-limitations.md` | Everyone. Read before relying on a feature. |
| `docs/release-checklist.md`, `docs/legal-review-checklist.md` | Release owners |
| `infra/observability/README.md` | Dashboards and alerts |
| `.kiro/specs/societix-platform/` | Requirements, design, task plan |

## Status

All planned tasks are implemented. The Docker-based integration tests, the database migrations on a real PostgreSQL, the backup scripts and the live end-to-end journeys have not been run yet. Privacy and tax features need qualified legal review before launch. See `docs/known-limitations.md`.
