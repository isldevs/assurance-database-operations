#!/bin/sh
# Local development only. Never remove or replace the existing cluster.
set -eu
if [ "$(id -u)" = 0 ]; then
    if [ -s "$PGDATA/PG_VERSION" ]; then
        exec gosu postgres /bin/sh "$0" "$@"
    fi
    exec /usr/local/bin/docker-entrypoint.sh "$@"
fi

marker="$PGDATA/.wso2-initialized"
if [ -L "$marker" ] || [ ! -f "$marker" ]; then
    echo '[ERROR] Existing cluster has no valid initialization marker' >&2
    exit 1
fi
if printf '%s\n' WSO2_IS_7.3.0_SCHEMA_V2 | cmp -s - "$marker"; then
    exec /usr/local/bin/docker-entrypoint.sh "$@"
fi
printf '%s\n' WSO2_IS_7.3.0 | cmp -s - "$marker" || {
    echo '[ERROR] Unknown schema version' >&2; exit 1;
}

# Keep the temporary server accessible only inside this container.
pg_ctl -D "$PGDATA" -o "-c listen_addresses=127.0.0.1 -p 5432" -w -t 120 start
trap 'pg_ctl -D "$PGDATA" -m fast -w stop' EXIT
trap 'exit 143' TERM
trap 'exit 130' INT
migration=/opt/wso2/database/migrations/001-add-agent-database.sh
/bin/sh "$migration" --preflight-only

# Retain a private logical backup on the existing persistent volume.
umask 077
backup=$(mktemp -d "$PGDATA/.dbops-pre-v2-backup.XXXXXX")
PGPASSWORD="$POSTGRES_PASSWORD" PGCONNECT_TIMEOUT=5 pg_dumpall     -h 127.0.0.1 -p 5432 -U "$POSTGRES_USER" -w     -f "$backup/cluster.sql"
test -s "$backup/cluster.sql"
grep -q '^-- PostgreSQL database cluster dump complete' "$backup/cluster.sql"
(cd "$backup"; sha256sum cluster.sql > SHA256SUMS; sha256sum -c SHA256SUMS)
sync
echo "[OK] Private pre-migration backup retained: $backup"
/bin/sh "$migration" --apply
pg_ctl -D "$PGDATA" -m fast -w stop
trap - EXIT TERM INT
exec /usr/local/bin/docker-entrypoint.sh "$@"
