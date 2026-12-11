#!/usr/bin/env bash
# Restore an encrypted Societix backup. Usage:
#   restore.sh db    <societix-db-*.dump.gpg>    <target-database>
#   restore.sh files <societix-files-*.tar.gz.gpg> <target-directory>
# Required env: BACKUP_PASSPHRASE_FILE. For `db`: PGHOST PGPORT PGUSER (+ PGPASSWORD/.pgpass).
# Optional: PG_RESTORE_CMD (e.g. "docker exec -i societix-postgres pg_restore").
#
# The target database must already exist and be EMPTY (createdb first). This script never
# drops anything. Restore into a scratch database first (see verify-restore.sh), then
# follow docs/backup-restore.md to cut over.
set -euo pipefail
umask 077

mode="${1:-}"; src="${2:-}"; target="${3:-}"
[ -n "$mode" ] && [ -f "$src" ] && [ -n "$target" ] || { sed -n '2,6p' "$0" >&2; exit 2; }
: "${BACKUP_PASSPHRASE_FILE:?set BACKUP_PASSPHRASE_FILE}"
PG_RESTORE_CMD="${PG_RESTORE_CMD:-pg_restore}"

decrypt() {
  gpg --batch --quiet --pinentry-mode loopback --decrypt --passphrase-file "$BACKUP_PASSPHRASE_FILE" "$1"
}

case "$mode" in
  db)
    decrypt "$src" | $PG_RESTORE_CMD --no-owner --no-privileges --exit-on-error -d "$target"
    echo "[restore] database restored into $target"
    ;;
  files)
    mkdir -p "$target"
    [ -z "$(ls -A "$target")" ] || { echo "target directory not empty: $target" >&2; exit 1; }
    decrypt "$src" | tar -C "$target" -xzf -
    echo "[restore] files restored into $target"
    ;;
  *) echo "unknown mode: $mode" >&2; exit 2 ;;
esac
