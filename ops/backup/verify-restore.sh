#!/usr/bin/env bash
# Restore-verification drill: restores the newest (or given) DB backup into a throwaway
# database, checks it, then drops that scratch database. Run at least monthly and after any
# change to the backup process. Exits non-zero on any failure.
#   verify-restore.sh [db-backup-file]
# Required env: BACKUP_PASSPHRASE_FILE, PGHOST/PGPORT/PGUSER (+ password); the role needs
# CREATEDB. Optional: BACKUP_DIR (default /var/backups/societix), FILES_BACKUP (a files
# archive to test-extract), CREATEDB_CMD/DROPDB_CMD/PSQL_CMD for non-host setups
# (e.g. "docker exec -i societix-postgres psql -U postgres").
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
BACKUP_DIR="${BACKUP_DIR:-/var/backups/societix}"
CREATEDB_CMD="${CREATEDB_CMD:-createdb}"
DROPDB_CMD="${DROPDB_CMD:-dropdb}"
PSQL_CMD="${PSQL_CMD:-psql}"

db_backup="${1:-$(ls -1t "$BACKUP_DIR"/societix-db-*.dump.gpg 2>/dev/null | head -n1 || true)}"
[ -f "$db_backup" ] || { echo "no DB backup found" >&2; exit 1; }
scratch="societix_verify_$(date -u +%Y%m%d%H%M%S)"
tmp_files=""
cleanup() {
  $DROPDB_CMD --if-exists "$scratch" >/dev/null 2>&1 || true
  [ -n "$tmp_files" ] && rm -rf "$tmp_files"
}
trap cleanup EXIT

echo "[verify] restoring $db_backup into $scratch"
$CREATEDB_CMD "$scratch"
"$here/restore.sh" db "$db_backup" "$scratch"

# Sanity: Flyway history exists, has no failed migration, and core tables hold readable data.
failed="$($PSQL_CMD -d "$scratch" -At -c "select count(*) from flyway_schema_history where success = false")"
applied="$($PSQL_CMD -d "$scratch" -At -c "select count(*) from flyway_schema_history where success = true")"
tables="$($PSQL_CMD -d "$scratch" -At -c "select count(*) from information_schema.tables where table_schema='public'")"
[ "$failed" = "0" ] || { echo "[verify] FAIL: $failed failed migrations in history" >&2; exit 1; }
[ "$applied" -gt 0 ] || { echo "[verify] FAIL: no applied migrations" >&2; exit 1; }
[ "$tables" -gt 1 ] || { echo "[verify] FAIL: no application tables restored" >&2; exit 1; }
echo "[verify] DB OK: $applied migrations, $tables tables"

if [ -n "${FILES_BACKUP:-}" ]; then
  tmp_files="$(mktemp -d)"
  "$here/restore.sh" files "$FILES_BACKUP" "$tmp_files/files"
  echo "[verify] files OK: $(find "$tmp_files/files" -type f | wc -l) files extracted"
fi
echo "[verify] PASS"
