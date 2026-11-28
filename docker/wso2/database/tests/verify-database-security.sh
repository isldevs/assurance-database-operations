#!/bin/sh

set -eu

# ============================================================
# PostgreSQL connection environment
# ============================================================

export LC_ALL=C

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
    export PGTARGETSESSIONATTRS=read-write
    export PGLOADBALANCEHOSTS=disable
    export PGSSLMODE=disable
    export PGGSSENCMODE=disable
    export PGCLIENTENCODING=UTF8
    export PGTZ=UTC
    export PGAPPNAME=dbops-wso2-security-regression
    export PGOPTIONS="-c statement_timeout=10000 -c lock_timeout=3000 -c search_path=pg_catalog"
}

sanitize_connection_environment

# ============================================================
# Constants and execution state
# ============================================================

EXPECTED_TOTAL=70

IDENTITY_OWNER="wso2_identity_owner"
SHARED_OWNER="wso2_shared_owner"
AGENT_OWNER="wso2_agent_owner"

PASSED=0
FAILED=0

GUARD_VERIFIED=0

LOCK_HOLDER_PID=""
LOCK_HOLDER_OUTPUT=""

# ============================================================
# Logging
# ============================================================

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

cleanup() {
    if [ -n "$LOCK_HOLDER_PID" ]; then
        kill "$LOCK_HOLDER_PID" 2>/dev/null || :
        wait "$LOCK_HOLDER_PID" 2>/dev/null || :
    fi

    if [ -n "$LOCK_HOLDER_OUTPUT" ]; then
        rm -f -- "$LOCK_HOLDER_OUTPUT"
    fi

    unset PASSWORD
    unset PGPASSWORD
}

trap cleanup EXIT
trap 'exit 129' HUP
trap 'exit 130' INT
trap 'exit 143' TERM

# ============================================================
# Environment validation
# ============================================================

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

# ============================================================
# Disposable execution authorization
# ============================================================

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

    printf '%s\n' "WSO2_IS_7.3.0_SCHEMA_V2" |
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

# ============================================================
# SQL execution
# ============================================================

run_sql() {
    [ "$GUARD_VERIFIED" -eq 1 ] ||
        fatal "SQL execution is not authorized"

    PGPASSWORD="$PASSWORD" \
        psql -X -w -Atq \
            -h 127.0.0.1 \
            -p 5432 \
            -U "$USERNAME" \
            -d "$DATABASE" \
            -v ON_ERROR_STOP=1 \
            -v VERBOSITY=verbose \
            -c "$1"
}

# ============================================================
# Assertion helpers
# ============================================================

assert_value() {
    if output="$(run_sql "$3" 2>&1)" &&
       [ "$output" = "$2" ]; then
        pass "$1"
    else
        fail "$1: unexpected query result"
    fi
}

assert_allowed() {
    if output="$(run_sql "$2" 2>&1)"; then
        pass "$1"
    else
        fail "$1: operation failed"
    fi
}

assert_sqlstate() {
    if output="$(run_sql "$3" 2>&1)"; then
        fail "$1: operation unexpectedly succeeded"
    elif printf '%s\n' "$output" |
        grep -Eq "(ERROR|FATAL):[[:space:]]+$2:"; then
        pass "$1"
    else
        fail "$1: unexpected SQLSTATE"
    fi
}

assert_denied() {
    assert_sqlstate "$1" "42501" "$2"
}

assert_connection_denied() {
    if output="$(run_sql "SELECT 1" 2>&1)"; then
        fail "$1: connection unexpectedly allowed"
    elif printf '%s\n' "$output" |
        grep -Fq "permission denied for database \"$DATABASE\"" &&
        printf '%s\n' "$output" |
        grep -Fq "User does not have CONNECT privilege."; then
        pass "$1"
    else
        fail "$1: unexpected connection error"
    fi
}

authentication_rejected() {
    if auth_output="$(run_sql "SELECT 1" 2>&1)"; then
        return 1
    fi

    printf '%s\n' "$auth_output" |
        grep -Fq "password authentication failed for user \"$USERNAME\""
}

assert_authentication_denied() {
    if authentication_rejected; then
        pass "$1"
    else
        fail "$1: expected authentication rejection"
    fi
}

# ============================================================
# A01-A20: Runtime security per database
# ============================================================

verify_runtime() {
    label="$1"
    USERNAME="$2"
    PASSWORD="$3"
    DATABASE="$4"
    OTHER_DATABASE_ONE="$5"
    OTHER_DATABASE_TWO="$6"
    OWNER="$7"

    original_database="$DATABASE"
    original_password="$PASSWORD"

    section "$label DATABASE SECURITY"

    assert_value \
        "$label A01 Runtime authentication" \
        "$USERNAME" \
        "SELECT current_user"

    assert_value \
        "$label A02 Database ownership" \
        "$OWNER" \
        "SELECT pg_get_userbyid(datdba)
         FROM pg_database
         WHERE datname = current_database()"

    assert_value \
        "$label A03 Public schema ownership" \
        "$OWNER" \
        "SELECT pg_get_userbyid(nspowner)
         FROM pg_namespace
         WHERE nspname = 'public'"

    assert_value \
        "$label A04 Restricted runtime role attributes" \
        "t" \
        "SELECT rolcanlogin
             AND NOT rolinherit
             AND NOT rolsuper
             AND NOT rolcreatedb
             AND NOT rolcreaterole
             AND NOT rolreplication
             AND NOT rolbypassrls
         FROM pg_roles
         WHERE rolname = current_user"

    assert_denied \
        "$label A05 CREATE TABLE rejected" \
        "BEGIN;
         CREATE TABLE public.dbops_security_probe(id integer);
         ROLLBACK;"

    assert_denied \
        "$label A06 CREATE SCHEMA rejected" \
        "BEGIN;
         CREATE SCHEMA dbops_security_probe;
         ROLLBACK;"

    assert_denied \
        "$label A07 CREATE ROLE rejected" \
        "BEGIN;
         CREATE ROLE dbops_security_probe;
         ROLLBACK;"

    assert_denied \
        "$label A08 SET ROLE owner rejected" \
        "BEGIN;
         SET ROLE \"$OWNER\";
         ROLLBACK;"

    assert_denied \
        "$label A09 CREATE TEMP TABLE rejected" \
        "BEGIN;
         CREATE TEMP TABLE dbops_security_probe(id integer);
         ROLLBACK;"

    if table_name="$(run_sql "
        SELECT format('%I.%I', n.nspname, c.relname)
        FROM pg_class c
        JOIN pg_namespace n ON n.oid = c.relnamespace
        WHERE n.nspname = 'public'
          AND c.relkind = 'r'
        ORDER BY c.relname
        LIMIT 1
    ")" && [ -n "$table_name" ]; then

        pass "$label A10 Vendor table discovered"

        assert_allowed \
            "$label A11 Vendor table SELECT permitted" \
            "SELECT 1 FROM $table_name LIMIT 1"

        assert_denied \
            "$label A12 ALTER TABLE rejected" \
            "BEGIN;
             ALTER TABLE $table_name
                 ADD COLUMN dbops_security_probe integer;
             ROLLBACK;"

        assert_denied \
            "$label A13 DROP TABLE rejected" \
            "BEGIN;
             DROP TABLE $table_name CASCADE;
             ROLLBACK;"

        assert_denied \
            "$label A14 TRUNCATE TABLE rejected" \
            "BEGIN;
             TRUNCATE TABLE $table_name CASCADE;
             ROLLBACK;"
    else
        fail "$label A10 Vendor table discovery failed"
        fail "$label A11 SELECT verification unavailable"
        fail "$label A12 ALTER verification unavailable"
        fail "$label A13 DROP verification unavailable"
        fail "$label A14 TRUNCATE verification unavailable"
    fi

    DATABASE="$OTHER_DATABASE_ONE"

    assert_connection_denied \
        "$label A15 First foreign database rejected"

    DATABASE="$OTHER_DATABASE_TWO"

    assert_connection_denied \
        "$label A16 Second foreign database rejected"

    DATABASE="postgres"

    assert_connection_denied \
        "$label A17 Administrative database rejected"

    DATABASE="template1"

    assert_connection_denied \
        "$label A18 Template1 database rejected"

    DATABASE="$original_database"

    assert_value \
        "$label A19 Public routine EXECUTE denied" \
        "t" \
        "SELECT NOT EXISTS (
             SELECT 1
             FROM pg_proc p
             JOIN pg_namespace n
               ON n.oid = p.pronamespace
             WHERE n.nspname = 'public'
               AND has_function_privilege(
                   current_user, p.oid, 'EXECUTE'
               )
         )"

    # Derive a guaranteed different password without printing it.

    case "$original_password" in
        0*)
            PASSWORD="1${original_password#?}"
            ;;
        *)
            PASSWORD="0${original_password#?}"
            ;;
    esac

    assert_authentication_denied \
        "$label A20 Invalid password rejected"

    unset PASSWORD
    unset original_password
}

# ============================================================
# A21-A24: Authentication security
# ============================================================

verify_authentication() {
    section "GLOBAL AUTHENTICATION SECURITY"

    USERNAME="$POSTGRES_USER"
    PASSWORD="$POSTGRES_PASSWORD"
    DATABASE="postgres"

    assert_value \
        "A21 SCRAM password encryption enabled" \
        "scram-sha-256" \
        "SHOW password_encryption"

    assert_value \
        "A22 Three runtime roles use SCRAM verifiers" \
        "3" \
        "SELECT count(*)
         FROM pg_authid
         WHERE rolname IN (
             '$WSO2_IDENTITY_DB_USERNAME',
             '$WSO2_SHARED_DB_USERNAME',
             '$WSO2_AGENT_DB_USERNAME'
         )
         AND rolpassword LIKE 'SCRAM-SHA-256\$%'"

    assert_value \
        "A23 Host authentication rules require SCRAM" \
        "t" \
        "SELECT count(*) > 0
             AND bool_and(
                 auth_method = 'scram-sha-256'
                 AND error IS NULL
             )
         FROM pg_hba_file_rules
         WHERE type LIKE 'host%'"

    rejected=0

    USERNAME="$WSO2_IDENTITY_DB_USERNAME"
    DATABASE="$WSO2_IDENTITY_DB_NAME"

    PASSWORD="$WSO2_SHARED_DB_PASSWORD"
    if authentication_rejected; then
        rejected=$((rejected + 1))
    fi

    PASSWORD="$WSO2_AGENT_DB_PASSWORD"
    if authentication_rejected; then
        rejected=$((rejected + 1))
    fi

    USERNAME="$WSO2_SHARED_DB_USERNAME"
    DATABASE="$WSO2_SHARED_DB_NAME"

    PASSWORD="$WSO2_IDENTITY_DB_PASSWORD"
    if authentication_rejected; then
        rejected=$((rejected + 1))
    fi

    PASSWORD="$WSO2_AGENT_DB_PASSWORD"
    if authentication_rejected; then
        rejected=$((rejected + 1))
    fi

    USERNAME="$WSO2_AGENT_DB_USERNAME"
    DATABASE="$WSO2_AGENT_DB_NAME"

    PASSWORD="$WSO2_IDENTITY_DB_PASSWORD"
    if authentication_rejected; then
        rejected=$((rejected + 1))
    fi

    PASSWORD="$WSO2_SHARED_DB_PASSWORD"
    if authentication_rejected; then
        rejected=$((rejected + 1))
    fi

    if [ "$rejected" -eq 6 ]; then
        pass "A24 All six cross-password attempts rejected"
    else
        fail "A24 Cross-password isolation failed: $rejected/6"
    fi

    unset PASSWORD
}

# ============================================================
# A25-A28: Execution and environment security
# ============================================================

verify_environment_security() {
    section "EXECUTION AND ENVIRONMENT SECURITY"

    if [ "$GUARD_VERIFIED" -eq 1 ]; then
        pass "A25 Disposable fixture authorization verified"
    else
        fatal "Disposable fixture authorization was lost"
    fi

    USERNAME="$WSO2_IDENTITY_DB_USERNAME"
    PASSWORD="$WSO2_IDENTITY_DB_PASSWORD"
    DATABASE="$WSO2_IDENTITY_DB_NAME"

    if (
        export PGHOSTADDR=192.0.2.1
        sanitize_connection_environment

        [ "${PGHOSTADDR+x}" != "x" ] &&
        [ "$(run_sql "SELECT current_user")" = "$USERNAME" ]
    ); then
        pass "A26 Inherited PGHOSTADDR neutralized"
    else
        fail "A26 PGHOSTADDR environment isolation failed"
    fi

    if (
        export PGSERVICE=dbops_nonexistent_service
        sanitize_connection_environment

        [ "${PGSERVICE+x}" != "x" ] &&
        [ "$(run_sql "SELECT current_user")" = "$USERNAME" ]
    ); then
        pass "A27 Inherited PGSERVICE neutralized"
    else
        fail "A27 PGSERVICE environment isolation failed"
    fi

    if (
        export PGSERVICEFILE=/nonexistent/dbops-service.conf
        sanitize_connection_environment

        [ "${PGSERVICEFILE+x}" != "x" ] &&
        [ "$(run_sql "SELECT current_user")" = "$USERNAME" ]
    ); then
        pass "A28 Inherited PGSERVICEFILE neutralized"
    else
        fail "A28 PGSERVICEFILE environment isolation failed"
    fi

    unset PASSWORD
}

# ============================================================
# A29-A30: Statement and lock timeout enforcement
# ============================================================

verify_timeout_security() {
    section "TIMEOUT SECURITY"

    USERNAME="$WSO2_IDENTITY_DB_USERNAME"
    PASSWORD="$WSO2_IDENTITY_DB_PASSWORD"
    DATABASE="$WSO2_IDENTITY_DB_NAME"

    assert_sqlstate \
        "A29 Statement timeout enforced" \
        "57014" \
        "BEGIN;
         SET LOCAL statement_timeout = '200ms';
         SELECT pg_sleep(2);
         ROLLBACK;"

    # Advisory lock contention avoids modifying vendor tables.
    # The lock holder uses a separate disposable connection.

    umask 077

    LOCK_HOLDER_OUTPUT="$(mktemp /tmp/dbops-lock-holder.XXXXXX)" ||
        fatal "Unable to create lock-holder output file"

    PGPASSWORD="$PASSWORD" \
    PGAPPNAME=dbops-security-lock-holder \
        psql -X -w -Atq \
            -h 127.0.0.1 \
            -p 5432 \
            -U "$USERNAME" \
            -d "$DATABASE" \
            -v ON_ERROR_STOP=1 \
            -c "SELECT pg_advisory_lock(726401, 30001);
                SELECT pg_sleep(8);" \
            > "$LOCK_HOLDER_OUTPUT" 2>&1 &

    LOCK_HOLDER_PID=$!

    lock_ready=0
    attempt=0

    while [ "$attempt" -lt 20 ]; do
        if ! kill -0 "$LOCK_HOLDER_PID" 2>/dev/null; then
            break
        fi

        if lock_state="$(run_sql "
            SELECT EXISTS (
                SELECT 1
                FROM pg_locks l
                JOIN pg_stat_activity a ON a.pid = l.pid
                WHERE l.locktype = 'advisory'
                  AND l.classid = 726401
                  AND l.objid = 30001
                  AND l.objsubid = 2
                  AND l.granted
                  AND a.application_name =
                      'dbops-security-lock-holder'
                  AND a.usename = current_user
                  AND a.datname = current_database()
            )
        ")" && [ "$lock_state" = "t" ]; then
            lock_ready=1
            break
        fi

        attempt=$((attempt + 1))
        sleep 0.1
    done

    if [ "$lock_ready" -eq 1 ]; then
        assert_sqlstate \
            "A30 Lock timeout enforced" \
            "55P03" \
            "BEGIN;
             SET LOCAL statement_timeout = '3s';
             SET LOCAL lock_timeout = '200ms';
             SELECT pg_advisory_xact_lock(726401, 30001);
             ROLLBACK;"
    else
        fail "A30 Lock contention fixture unavailable"
    fi

    kill "$LOCK_HOLDER_PID" 2>/dev/null || :
    wait "$LOCK_HOLDER_PID" 2>/dev/null || :

    LOCK_HOLDER_PID=""

    rm -f -- "$LOCK_HOLDER_OUTPUT"

    LOCK_HOLDER_OUTPUT=""

    unset PASSWORD
}

# ============================================================
# Main execution
# ============================================================

main() {
    section "WSO2 DATABASE SECURITY REGRESSION"

    validate_environment

    verify_disposable_guard "$@"

    verify_runtime \
        "IDENTITY" \
        "$WSO2_IDENTITY_DB_USERNAME" \
        "$WSO2_IDENTITY_DB_PASSWORD" \
        "$WSO2_IDENTITY_DB_NAME" \
        "$WSO2_SHARED_DB_NAME" \
        "$WSO2_AGENT_DB_NAME" \
        "$IDENTITY_OWNER"

    verify_runtime \
        "SHARED" \
        "$WSO2_SHARED_DB_USERNAME" \
        "$WSO2_SHARED_DB_PASSWORD" \
        "$WSO2_SHARED_DB_NAME" \
        "$WSO2_IDENTITY_DB_NAME" \
        "$WSO2_AGENT_DB_NAME" \
        "$SHARED_OWNER"

    verify_runtime \
        "AGENT" \
        "$WSO2_AGENT_DB_USERNAME" \
        "$WSO2_AGENT_DB_PASSWORD" \
        "$WSO2_AGENT_DB_NAME" \
        "$WSO2_IDENTITY_DB_NAME" \
        "$WSO2_SHARED_DB_NAME" \
        "$AGENT_OWNER"

    verify_authentication
    verify_environment_security
    verify_timeout_security

    TOTAL=$((PASSED + FAILED))

    section "SECURITY TEST SUMMARY"

    printf 'Expected    : %s\n' "$EXPECTED_TOTAL"
    printf 'Total tests : %s\n' "$TOTAL"
    printf 'Passed      : %s\n' "$PASSED"
    printf 'Failed      : %s\n' "$FAILED"

    [ "$TOTAL" -eq "$EXPECTED_TOTAL" ] ||
        fatal "Unexpected security assertion count"

    [ "$FAILED" -eq 0 ] ||
        fatal "Database security regression failed"

    printf '\n[OK] All database security tests passed\n'
}

main "$@"
