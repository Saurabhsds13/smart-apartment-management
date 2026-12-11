# Release and rollback

## Release procedure

1. CI green on the release commit (`./mvnw -o -DforkCount=0 test`, frontend `npm test`, `npm run build`). On a Docker-capable runner also run `./mvnw verify -Ddocker.available=true` so the `*IT` classes (RLS, migrations) run.
2. Take a fresh backup (`ops/backup/backup.sh`) and confirm it exists.
3. Build the backend jar (`./mvnw package`) and frontend (`npm run build`). Tag the commit.
4. Deploy the jar. Flyway runs pending migrations on startup as `SOCIETIX_FLYWAY_USERNAME`.
5. Publish the new `frontend/dist`.
6. Smoke test through the TLS proxy: login, a tenant-scoped read, file download, `/actuator/health` from the private network.

## Rollback

Flyway migrations are forward-only. Do not edit or delete an applied migration, and do not run `flyway undo` against production.

- **Code-only problem (no schema change in the release):** redeploy the previous jar and frontend build.
- **Release included migrations:** write a compensating forward migration (a new `V<n+1>__revert_<what>.sql`) that undoes or neutralises the change, ship it as a new release, and redeploy.
- **Prefer expand/contract migrations** so the previous jar still works with the new schema: add nullable columns/tables in release N; remove old structures in release N+1 or later, after N is stable. This makes "redeploy previous jar" a safe first response.
- **Data corruption or a destructive migration:** restore from backup following `docs/backup-restore.md`, then redeploy the last good jar. Data written after the backup is lost; record the gap.

## Checklist for migrations that cannot be rolled back by redeploying

- Drops or renames columns/tables, or rewrites data: split into expand and contract releases.
- New `NOT NULL` without a default on a populated table: add nullable, backfill, then constrain.
- New tenant-owned table: includes RLS policy and `FORCE ROW LEVEL SECURITY` (see `infra/README.md`).
