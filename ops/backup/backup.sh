#!/usr/bin/env bash
# Societix encrypted backup: PostgreSQL dump + file-store archive, 35-day rolling retention.
# Req 17.8, A3. Run from cron/systemd timer on the host (daily recommended).
#
# Required env:
#   BACKUP_PASSPHRASE_FILE  file containing the encryption passphrase (mode 600, kept OUTSIDE
#                           the backup directory; store a copy in the secret store)
#   PGHOST PGPORT PGUSER PGDATABASE, and PGPASSWORD or ~/.pgpass   (use a read-capable role)
#   FILES_DIR               file-store directory (SOCIETIX_STORAGE_LOCATION / SOCIETIX_FILES_STORAGE_DIR)
# Optional:
#   BACKUP_DIR (default /var/backups/societix)   RETENTION_DAYS (default 35)
#   PG_DUMP_CMD  override, e.g. "docker exec -i societix-postgres pg_dump" for the compose stack
set -euo pipefail
umask 077

: "${BACKUP_PASSPHRASE_FILE:?set BACKUP_PASSPHRASE_FILE}"
: "${PGDATABASE:?set PGDATABASE}"
: "${FILES_DIR:?set FILES_DIR}"
BACKUP_DIR="${BACKUP_DIR:-/var/backups/societix}"
RETENTION_DAYS="${RETENTION_DAYS:-35}"
PG_DUMP_CMD="${PG_DUMP_CMD:-pg_dump}"
[ -s "$BACKUP_PASSPHRASE_FILE" ] || { echo "passphrase file missing or empty" >&2; exit 1; }

ts="$(date -u +%Y%m%dT%H%M%SZ)"
mkdir -p "$BACKUP_DIR"
db_out="$BACKUP_DIR/societix-db-$ts.dump.gpg"
files_out="$BACKUP_DIR/societix-files-$ts.tar.gz.gpg"

encrypt() {
  gpg --batch --yes --quiet --pinentry-mode loopback --symmetric --cipher-algo AES256 \
      --passphrase-file "$BACKUP_PASSPHRASE_FILE" -o "$1"
}

echo "[backup] database -> $db_out"
# Custom format (-Fc): compressed and usable with pg_restore. Write to .partial, then rename,
# so an interrupted run never leaves a file that looks complete.
$PG_DUMP_CMD -Fc --no-owner --no-privileges "$PGDATABASE" | encrypt "$db_out.partial"
mv "$db_out.partial" "$db_out"

echo "[backup] files    -> $files_out"
tar -C "$FILES_DIR" -czf - . | encrypt "$files_out.partial"
mv "$files_out.partial" "$files_out"

( cd "$BACKUP_DIR" && sha256sum "$(basename "$db_out")" "$(basename "$files_out")" >> SHA256SUMS )

echo "[backup] pruning backups older than $RETENTION_DAYS days"
find "$BACKUP_DIR" -maxdepth 1 -type f \( -name 'societix-db-*.gpg' -o -name 'societix-files-*.gpg' \) \
     -mtime +"$RETENTION_DAYS" -print -delete
find "$BACKUP_DIR" -maxdepth 1 -type f -name '*.partial' -mtime +1 -delete

echo "[backup] done $ts"
# Off-host copy (required for real DR; same-host backups do not survive host loss), e.g.:
#   aws s3 sync "$BACKUP_DIR" s3://<bucket>/societix/ --sse
