# Backup and restore

Scripts live in `ops/backup/` (bash; need `gpg`, `pg_dump`/`pg_restore`, `tar`). Req 17.8, A3.

## What is backed up

| Item | Method | Retention |
|---|---|---|
| PostgreSQL database | `pg_dump -Fc`, encrypted with GPG AES-256 | 35 days rolling |
| File store (`SOCIETIX_FILES_STORAGE_DIR`) | `tar.gz`, encrypted with GPG AES-256 | 35 days rolling |

Not backed up: `.env`/secrets. Keep them in the secret store. Back up the secrets that make data readable: `SOCIETIX_MFA_ENCRYPTION_KEY` (TOTP secrets are unreadable without it) and the backup passphrase itself, in a location separate from the backups.

## Taking backups

```
export BACKUP_PASSPHRASE_FILE=/etc/societix/backup.pass   # mode 600
export PGHOST=... PGUSER=... PGDATABASE=societix          # PGPASSWORD or ~/.pgpass
export FILES_DIR=/var/societix/files
ops/backup/backup.sh
```

Schedule daily, e.g. cron `15 2 * * * /opt/societix/ops/backup/backup.sh`. Each run writes `societix-db-<UTC>.dump.gpg` and `societix-files-<UTC>.tar.gz.gpg` to `BACKUP_DIR` (default `/var/backups/societix`), appends checksums to `SHA256SUMS`, and deletes files older than 35 days. Copy `BACKUP_DIR` off the host after each run (object storage with server-side encryption); a same-host backup does not survive host loss.

For the compose stack, run with `PG_DUMP_CMD="docker exec -i societix-postgres pg_dump -U postgres"` and `FILES_DIR` pointing at the `app-files` volume mount.

Take the DB and file backups together. The restored files should match the restored database as closely as possible; files uploaded between the two dumps can be orphaned or missing.

## Restore procedure

1. Stop the app (or put the proxy in maintenance mode) to prevent writes.
2. Verify integrity: `sha256sum -c SHA256SUMS --ignore-missing`.
3. Create an empty database: `createdb societix_restored`.
4. `ops/backup/restore.sh db societix-db-<ts>.dump.gpg societix_restored`.
5. Restore files into an empty directory: `ops/backup/restore.sh files societix-files-<ts>.tar.gz.gpg /var/societix/files`.
6. Grant the runtime role DML on the restored schema (dumps are made with `--no-owner --no-privileges`; re-run the grants from `infra/README.md`). Confirm the runtime role is still non-superuser and not `BYPASSRLS`.
7. Point `SOCIETIX_DB_URL` at the restored database and start the app. Flyway validates the history on startup.
8. Smoke test: log in, open an invoice, download a file.

## Restore verification drill

Run monthly and after any change to the backup process:

```
ops/backup/verify-restore.sh                       # newest DB backup
FILES_BACKUP=/var/backups/societix/societix-files-<ts>.tar.gz.gpg ops/backup/verify-restore.sh
```

It restores into a throwaway database, checks that Flyway history has applied migrations and none failed, that application tables exist, optionally test-extracts the files archive, then drops the scratch database. A non-zero exit means the backup is not usable; investigate before the next retention cycle deletes older good copies. Record the date and result of each drill.

These scripts were written and reviewed but not executed in the authoring environment (no Docker, PostgreSQL or gpg available). Run the first drill in a staging environment before relying on them.
