# Local demo data

Development-only seed for reviewing the UI. Loaded by the `local` Spring profile only (`spring.flyway.locations` adds `classpath:db/devdata`). The default and `prod` profiles never see it.

## Run

1. PostgreSQL 16 with the roles from `infra/db-init/01-create-app-role.sh` (or `docker compose up`, which uses the `local` profile by default).
2. Backend, from `backend/`:
   ```
   export SOCIETIX_MFA_ENCRYPTION_KEY=$(openssl rand -base64 32)
   ./mvnw spring-boot:run -Dspring-boot.run.profiles=local
   ```
   Also set `SOCIETIX_DB_*` and `SOCIETIX_FLYWAY_*` if they differ from the defaults in `application.yml`. Flyway applies V1..V27 and then the V1000+ seed.
3. Frontend, from `frontend/`: `npm install`, then `npm run dev`. Open http://localhost:5173.

MFA enforcement is off under `local`, so the admin accounts sign in without an authenticator app.

## Accounts

Password for all: `Societix#Demo2024`

| Email | Role |
|---|---|
| platform.admin@societix.demo | Platform admin (no society) |
| society.admin@societix.demo | SOCIETY_ADMIN |
| facility.manager@societix.demo | FACILITY_MANAGER |
| accountant@societix.demo | ACCOUNTANT |
| guard@societix.demo | SECURITY_GUARD |
| owner@societix.demo | OWNER of A-101 |
| owner2@societix.demo | OWNER of A-102 |
| tenant@societix.demo | TENANT_RESIDENT of A-102 |
| maintenance@societix.demo | MAINTENANCE_STAFF |

Other data: Tower A (A-101, A-102, A-201) and Tower B (B-101, B-102), the active charge rule "Monthly Maintenance" (2500.00, equal per unit), the "Clubhouse" facility (manager approval, 06:00-22:00), two announcements, three maintenance requests and two visitor records.

## How the password is stored

`Sha256BCryptPasswordEncoder` hashes `BCrypt(Base64(SHA-256(utf8(password))))` at cost 10. To change the demo password, compute that value (for example with Python `bcrypt`) and replace the hash in `V1000__dev_demo_society_and_users.sql`.

## Reset

The seed uses fixed UUIDs and is applied once. To reload it, drop and recreate the local database, then start the backend again. Do not edit an applied V1000+ file on a database you want to keep (Flyway checksum validation fails). Local Flyway uses `out-of-order: true`, so a later V28+ schema migration still applies on top of a seeded database.
