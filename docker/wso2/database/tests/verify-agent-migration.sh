#!/bin/sh
set -eu
export LC_ALL=C
EXPECTED_TOTAL=93
PASSED=0
FAILED=0
GUARD_VERIFIED=0
IDENTITY_OWNER=wso2_identity_owner
SHARED_OWNER=wso2_shared_owner
AGENT_OWNER=wso2_agent_owner
sanitize_connection_environment() {
    unset PGHOSTADDR
    unset PGDATABASE
    unset PGUSER
    unset PGSERVICE
    unset PGSERVICEFILE
    unset PGSYSCONFDIR
    unset PGPASSWORD
    unset PGOPTIONS
    unset PGDATESTYLE
    unset PGGEQO
    unset PGREQUIRESSL
    unset PGSSLCERT
    unset PGSSLKEY
    unset PGSSLROOTCERT
    unset PGSSLCRL
    unset PGSSLCRLDIR
    unset PGSSLSNI
    unset PGSSLMINPROTOCOLVERSION
    unset PGSSLMAXPROTOCOLVERSION
    unset PGKRBSRVNAME
    unset PGGSSLIB
    unset PGGSSDELEGATION
    unset PGSSLNEGOTIATION
    unset PGSSLCERTMODE
    unset PGSSLPASSWORD
    unset PGSSLKEYLOGFILE

    export PGHOST=127.0.0.1
    export PGPORT=5432
    export PGCONNECT_TIMEOUT=5
    export PGPASSFILE=/dev/null
    export PGREQUIREAUTH=scram-sha-256
    export PGCHANNELBINDING=disable
    export PGTARGETSESSIONATTRS=primary
    export PGLOADBALANCEHOSTS=disable
    export PGSSLMODE=disable
    export PGGSSENCMODE=disable
    export PGCLIENTENCODING=UTF8
    export PGTZ=UTC
    export PGAPPNAME=dbops-wso2-runtime-regression
    export PGOPTIONS="-c default_transaction_read_only=on -c statement_timeout=10000 -c lock_timeout=3000 -c search_path=pg_catalog"
}
sanitize_connection_environment

section() {
    printf '\n========== %s ==========\n' "$1"
}

fatal() {
    printf '[ERROR] %s\n' "$1" >&2
    exit 1
}

pass() {
    PASSED=$((PASSED + 1))
    printf '[PASS] %s\n' "$1"
}

fail() {
    FAILED=$((FAILED + 1))
    printf '[FAIL] %s\n' "$1" >&2
}

validate_identifier() {
    case "$1" in
        ""|*[!a-z0-9_]*|[!a-z]*)
            fatal "Invalid PostgreSQL identifier"
            ;;
    esac

    [ "${#1}" -le 63 ] ||
        fatal "PostgreSQL identifier exceeds maximum length"
}

validate_password() {
    case "$1" in
        ""|*[!0-9a-f]*)
            fatal "Invalid disposable credential format"
            ;;
    esac

    [ "${#1}" -eq 64 ] ||
        fatal "Disposable credentials must contain 64 hexadecimal characters"
}

validate_environment() {
    : "${PGDATA:?PGDATA is required}"
    : "${POSTGRES_USER:?Administrator username is required}"
    : "${POSTGRES_PASSWORD:?Administrator password is required}"

    : "${WSO2_IDENTITY_DB_NAME:?Identity database is required}"
    : "${WSO2_IDENTITY_DB_USERNAME:?Identity username is required}"
    : "${WSO2_IDENTITY_DB_PASSWORD:?Identity password is required}"

    : "${WSO2_SHARED_DB_NAME:?Shared database is required}"
    : "${WSO2_SHARED_DB_USERNAME:?Shared username is required}"
    : "${WSO2_SHARED_DB_PASSWORD:?Shared password is required}"

    : "${WSO2_AGENT_DB_NAME:?Agent database is required}"
    : "${WSO2_AGENT_DB_USERNAME:?Agent username is required}"
    : "${WSO2_AGENT_DB_PASSWORD:?Agent password is required}"

    for identifier in \
        "$POSTGRES_USER" \
        "$WSO2_IDENTITY_DB_NAME" \
        "$WSO2_IDENTITY_DB_USERNAME" \
        "$WSO2_SHARED_DB_NAME" \
        "$WSO2_SHARED_DB_USERNAME" \
        "$WSO2_AGENT_DB_NAME" \
        "$WSO2_AGENT_DB_USERNAME"
    do
        validate_identifier "$identifier"
    done

    for database in \
        "$WSO2_IDENTITY_DB_NAME" \
        "$WSO2_SHARED_DB_NAME" \
        "$WSO2_AGENT_DB_NAME"
    do
        case "$database" in
            postgres|template0|template1)
                fatal "Reserved database name"
                ;;
        esac
    done

    database_count="$(
        printf '%s\n' \
            "$WSO2_IDENTITY_DB_NAME" \
            "$WSO2_SHARED_DB_NAME" \
            "$WSO2_AGENT_DB_NAME" |
            sort -u |
            wc -l
    )"

    [ "$database_count" -eq 3 ] ||
        fatal "Database identifiers must be unique"

    for role in \
        "$POSTGRES_USER" \
        "$WSO2_IDENTITY_DB_USERNAME" \
        "$WSO2_SHARED_DB_USERNAME" \
        "$WSO2_AGENT_DB_USERNAME"
    do
        case "$role" in
            pg_*)
                fatal "Reserved PostgreSQL role name"
                ;;
        esac
    done

    role_count="$(
        printf '%s\n' \
            "$POSTGRES_USER" \
            "$WSO2_IDENTITY_DB_USERNAME" \
            "$WSO2_SHARED_DB_USERNAME" \
            "$WSO2_AGENT_DB_USERNAME" \
            "$IDENTITY_OWNER" \
            "$SHARED_OWNER" \
            "$AGENT_OWNER" |
            sort -u |
            wc -l
    )"

    [ "$role_count" -eq 7 ] ||
        fatal "Role identifiers must be unique"

    validate_password "$POSTGRES_PASSWORD"
    validate_password "$WSO2_IDENTITY_DB_PASSWORD"
    validate_password "$WSO2_SHARED_DB_PASSWORD"
    validate_password "$WSO2_AGENT_DB_PASSWORD"

    [ "$POSTGRES_PASSWORD" != "$WSO2_IDENTITY_DB_PASSWORD" ] &&
    [ "$POSTGRES_PASSWORD" != "$WSO2_SHARED_DB_PASSWORD" ] &&
    [ "$POSTGRES_PASSWORD" != "$WSO2_AGENT_DB_PASSWORD" ] &&
    [ "$WSO2_IDENTITY_DB_PASSWORD" != "$WSO2_SHARED_DB_PASSWORD" ] &&
    [ "$WSO2_IDENTITY_DB_PASSWORD" != "$WSO2_AGENT_DB_PASSWORD" ] &&
    [ "$WSO2_SHARED_DB_PASSWORD" != "$WSO2_AGENT_DB_PASSWORD" ] ||
        fatal "Disposable credentials must be unique"
}

verify_disposable_guard() {
    [ "$#" -eq 1 ] ||
        fatal "Exactly one execution argument is required"

    [ "$1" = "--disposable-only" ] ||
        fatal "Unsupported execution mode"

    : "${DBOPS_REGRESSION_RUN_ID:?Regression run ID is required}"
    : "${DBOPS_REGRESSION_CLUSTER_ID:?Disposable cluster ID is required}"

    case "$DBOPS_REGRESSION_RUN_ID" in
        ""|*[!0-9a-f]*)
            fatal "Invalid regression run ID"
            ;;
    esac

    [ "${#DBOPS_REGRESSION_RUN_ID}" -eq 32 ] ||
        fatal "Invalid regression run ID length"

    case "$DBOPS_REGRESSION_CLUSTER_ID" in
        ""|*[!0-9]*)
            fatal "Invalid disposable cluster identifier"
            ;;
    esac

    [ -d "$PGDATA" ] ||
        fatal "PostgreSQL data directory is unavailable"

    sentinel="$PGDATA/.dbops-regression-disposable"

    [ -f "$sentinel" ] &&
    [ ! -L "$sentinel" ] ||
        fatal "Disposable fixture sentinel is missing or unsafe"

    printf '%s\n' \
        "$DBOPS_REGRESSION_RUN_ID" \
        "$DBOPS_REGRESSION_CLUSTER_ID" |
        cmp -s - "$sentinel" ||
        fatal "Disposable fixture sentinel does not match authorization"

    marker="$PGDATA/.wso2-initialized"

    [ -f "$marker" ] &&
    [ ! -L "$marker" ] ||
        fatal "Fixture initialization marker is missing or unsafe"

    printf '%s\n' "$EXPECTED_MARKER" |
        cmp -s - "$marker" ||
        fatal "Disposable fixture must have Schema V2"

    control_data="$(pg_controldata "$PGDATA")" ||
        fatal "Unable to inspect local cluster control data"

    local_cluster_id="$(
        printf '%s\n' "$control_data" |
            awk -F: '
                $1 == "Database system identifier" {
                    gsub(/[[:space:]]/, "", $2)
                    print $2
                }
            '
    )" || fatal "Unable to extract local cluster identity"

    case "$local_cluster_id" in
        ""|*[!0-9]*)
            fatal "Invalid local cluster identifier"
            ;;
    esac

    [ "$local_cluster_id" = "$DBOPS_REGRESSION_CLUSTER_ID" ] ||
        fatal "Local cluster is not the authorized disposable fixture"

    # The first SQL connection is permitted only after all
    # filesystem and local cluster checks have succeeded.

    server_cluster_id="$(
        PGPASSWORD="$POSTGRES_PASSWORD" \
            psql -X -w -Atq \
                -h 127.0.0.1 \
                -p 5432 \
                -U "$POSTGRES_USER" \
                -d postgres \
                -v ON_ERROR_STOP=1 \
                -c "SELECT system_identifier
                    FROM pg_catalog.pg_control_system()"
    )" || fatal "Unable to verify disposable server identity"

    [ "$server_cluster_id" = "$local_cluster_id" ] ||
        fatal "Connected server is not the authorized local cluster"

    server_data_directory="$(
        PGPASSWORD="$POSTGRES_PASSWORD" \
            psql -X -w -Atq \
                -h 127.0.0.1 \
                -p 5432 \
                -U "$POSTGRES_USER" \
                -d postgres \
                -v ON_ERROR_STOP=1 \
                -c "SHOW data_directory"
    )" || fatal "Unable to verify server data directory"

    local_path="$(realpath -e -- "$PGDATA")" ||
        fatal "Unable to resolve local data directory"

    server_path="$(realpath -e -- "$server_data_directory")" ||
        fatal "Unable to resolve server data directory"

    [ -n "$local_path" ] &&
    [ -n "$server_path" ] &&
    [ "$local_path" = "$server_path" ] ||
        fatal "Disposable server data directory mismatch"

    GUARD_VERIFIED=1
}

trap 'unset RUNTIME_PASSWORD PGPASSWORD' EXIT
trap 'exit 129' HUP
trap 'exit 130' INT
trap 'exit 143' TERM

[ "$#" -eq 2 ] || fatal "Expected marker and operation"
case "$1" in
    V1) EXPECTED_MARKER=WSO2_IS_7.3.0 ;;
    V2) EXPECTED_MARKER=WSO2_IS_7.3.0_SCHEMA_V2 ;;
    *) fatal "Unsupported marker" ;;
esac
operation="$2"
validate_environment
verify_disposable_guard --disposable-only
export PGOPTIONS='-c statement_timeout=30000 -c lock_timeout=3000 -c search_path=pg_catalog'
export PGPASSWORD="$POSTGRES_PASSWORD"
query() {
    psql -X -w -Atq -h 127.0.0.1 -p 5432 -U "$POSTGRES_USER" -d "$1" -v ON_ERROR_STOP=1 -c "$2"
}
case "$operation" in
    seed)
        [ "$EXPECTED_MARKER" = WSO2_IS_7.3.0 ] || fatal "Seed requires V1"
        query "$WSO2_IDENTITY_DB_NAME" "INSERT INTO public.idn_base_table(product_name) VALUES ('dbops-regression')"
        query "$WSO2_SHARED_DB_NAME" "INSERT INTO public.um_module(um_module_name) VALUES ('dbops-regression')"
        ;;
    snapshot)
        export PGOPTIONS='-c default_transaction_read_only=on -c statement_timeout=30000 -c lock_timeout=3000 -c search_path=pg_catalog'
        temp=$(mktemp)
        trap 'rm -f -- "$temp"; unset PGPASSWORD' EXIT
        for db in "$WSO2_IDENTITY_DB_NAME" "$WSO2_SHARED_DB_NAME"; do
            pg_dump -w -h 127.0.0.1 -p 5432 -U "$POSTGRES_USER" -d "$db" --schema=public --format=plain --file="$temp"
            # Recent pg_dump versions generate a random restrict token.
            sed '/^\\restrict /d; /^\\unrestrict /d' "$temp" > "$temp.normalized"
            hash=$(sha256sum "$temp.normalized")
            rm -f -- "$temp.normalized"
            printf '%s %s\n' "$db" "${hash%% *}"
            query "$db" "SELECT oid FROM pg_database WHERE datname=current_database()"
            query "$db" "SELECT c.oid, c.relname, c.relowner FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname='public' ORDER BY c.oid"
        done
        ;;
    *) fatal "Unsupported snapshot operation" ;;
esac
