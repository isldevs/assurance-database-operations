
#!/bin/sh

set -eu

export LC_ALL=C
export PGCONNECT_TIMEOUT=5

PASSED=0
FAILED=0

# ============================================================
# Required environment variables
# ============================================================

: "${POSTGRES_USER:?POSTGRES_USER is required}"
: "${POSTGRES_PASSWORD:?POSTGRES_PASSWORD is required}"

: "${WSO2_IDENTITY_DB_NAME:?WSO2_IDENTITY_DB_NAME is required}"
: "${WSO2_IDENTITY_DB_USERNAME:?WSO2_IDENTITY_DB_USERNAME is required}"
: "${WSO2_IDENTITY_DB_PASSWORD:?WSO2_IDENTITY_DB_PASSWORD is required}"

: "${WSO2_SHARED_DB_NAME:?WSO2_SHARED_DB_NAME is required}"
: "${WSO2_SHARED_DB_USERNAME:?WSO2_SHARED_DB_USERNAME is required}"
: "${WSO2_SHARED_DB_PASSWORD:?WSO2_SHARED_DB_PASSWORD is required}"

IDENTITY_OWNER="wso2_identity_owner"
SHARED_OWNER="wso2_shared_owner"

# ============================================================
# Logging
# ============================================================

section() {
    printf '\n========== %s ==========\n' "$1"
}

pass() {
    PASSED=$((PASSED + 1))
    printf '[PASS] %s\n' "$1"
}

fail() {
    FAILED=$((FAILED + 1))
    printf '[FAIL] %s\n' "$1" >&2
}

# ============================================================
# SQL execution
# ============================================================

run_sql() {
    PGPASSWORD="$PASSWORD" \
        psql -X \
        -h 127.0.0.1 \
        -p 5432 \
        -U "$USERNAME" \
        -d "$DATABASE" \
        -w \
        -Atq \
        -v ON_ERROR_STOP=1 \
        -v VERBOSITY=verbose \
        -c "$1"
}

# ============================================================
# Security assertions
# ============================================================

assert_allowed() {
    description="$1"
    sql="$2"

    if output=$(run_sql "$sql" 2>&1); then
        pass "$description"
    else
        fail "$description"
        printf '%s\n' "$output" >&2
    fi
}

assert_denied() {
    description="$1"
    sql="$2"

    if output=$(run_sql "$sql" 2>&1); then
        fail "$description: operation unexpectedly allowed"
    elif printf '%s\n' "$output" |
        grep -Eq '(ERROR|FATAL):[[:space:]]+42501:'; then
        pass "$description"
    else
        fail "$description: unexpected SQL error"
        printf '%s\n' "$output" >&2
    fi
}

assert_connection_denied() {
    description="$1"

    if output=$(run_sql "SELECT 1" 2>&1); then
        fail "$description: connection unexpectedly allowed"
    elif printf '%s\n' "$output" |
        grep -Fq "permission denied for database \"$DATABASE\"" &&
        printf '%s\n' "$output" |
        grep -Fq "User does not have CONNECT privilege."; then
        pass "$description"
    else
        fail "$description: unexpected connection error"
        printf '%s\n' "$output" >&2
    fi
}

assert_value() {
    description="$1"
    expected="$2"
    sql="$3"

    if output=$(run_sql "$sql" 2>&1); then
        if [ "$output" = "$expected" ]; then
            pass "$description"
        else
            fail "$description"

            printf 'Expected: %s\nActual: %s\n' \
                "$expected" "$output" >&2
        fi
    else
        fail "$description"
        printf '%s\n' "$output" >&2
    fi
}

# ============================================================
# Runtime database security
# ============================================================

verify_runtime() {
    label="$1"
    USERNAME="$2"
    PASSWORD="$3"
    DATABASE="$4"
    OTHER_DATABASE="$5"
    OWNER="$6"

    section "$label"

    assert_value \
        "Runtime authentication" \
        "$USERNAME" \
        "SELECT current_user"

    assert_value \
        "Database ownership" \
        "$OWNER" \
        "SELECT pg_get_userbyid(datdba)
         FROM pg_database
         WHERE datname = current_database()"

    assert_value \
        "Public schema ownership" \
        "$OWNER" \
        "SELECT pg_get_userbyid(nspowner)
         FROM pg_namespace
         WHERE nspname = 'public'"

    assert_value \
        "Restricted runtime role attributes" \
        "t" \
        "SELECT rolcanlogin
             AND NOT rolsuper
             AND NOT rolcreatedb
             AND NOT rolcreaterole
             AND NOT rolreplication
             AND NOT rolbypassrls
         FROM pg_roles
         WHERE rolname = current_user"

    assert_denied \
        "Create table rejected" \
        "BEGIN;
         CREATE TABLE public.dbops_security_probe(id integer);
         ROLLBACK;"

    assert_denied \
        "Create schema rejected" \
        "BEGIN;
         CREATE SCHEMA dbops_security_probe;
         ROLLBACK;"

    assert_denied \
        "Create role rejected" \
        "BEGIN;
         CREATE ROLE dbops_security_probe;
         ROLLBACK;"

    assert_denied \
        "Assume schema owner role rejected" \
        "BEGIN;
         SET ROLE $OWNER;
         ROLLBACK;"

    assert_denied \
        "Create temporary table rejected" \
        "BEGIN;
         CREATE TEMP TABLE dbops_security_probe(id integer);
         ROLLBACK;"

    if table_name=$(run_sql "
        SELECT format('%I.%I', n.nspname, c.relname)
        FROM pg_class c
        JOIN pg_namespace n ON n.oid = c.relnamespace
        WHERE n.nspname = 'public'
          AND c.relkind = 'r'
        ORDER BY c.relname
        LIMIT 1
    ") && [ -n "$table_name" ]; then

        pass "Vendor table discovered: $table_name"

        assert_allowed \
            "Vendor table SELECT permitted" \
            "SELECT 1 FROM $table_name LIMIT 1"

        assert_denied \
            "Alter vendor table rejected" \
            "BEGIN;
             ALTER TABLE $table_name
                 ADD COLUMN dbops_security_probe integer;
             ROLLBACK;"

        assert_denied \
            "Drop vendor table rejected" \
            "BEGIN;
             DROP TABLE $table_name CASCADE;
             ROLLBACK;"

        assert_denied \
            "Truncate vendor table rejected" \
            "BEGIN;
             TRUNCATE TABLE $table_name CASCADE;
             ROLLBACK;"
    else
        fail "Vendor table discovery"
        fail "Vendor table SELECT verification unavailable"
        fail "Vendor table ALTER verification unavailable"
        fail "Vendor table DROP verification unavailable"
        fail "Vendor table TRUNCATE verification unavailable"
    fi

    original_database="$DATABASE"

    DATABASE="$OTHER_DATABASE"

    assert_connection_denied \
        "Cross-database access rejected"

    DATABASE="postgres"

    assert_connection_denied \
        "Administrative database access rejected"

    DATABASE="$original_database"

    unset PASSWORD
}

# ============================================================
# Authentication security
# ============================================================

verify_authentication() {
    section "AUTHENTICATION SECURITY"

    USERNAME="$POSTGRES_USER"
    PASSWORD="$POSTGRES_PASSWORD"
    DATABASE="postgres"

    assert_value \
        "SCRAM-SHA-256 password encryption" \
        "scram-sha-256" \
        "SHOW password_encryption"

    assert_value \
        "Both runtime passwords use SCRAM verifiers" \
        "2" \
        "SELECT count(*)
         FROM pg_authid
         WHERE rolname IN (
             '$WSO2_IDENTITY_DB_USERNAME',
             '$WSO2_SHARED_DB_USERNAME'
         )
         AND rolpassword LIKE 'SCRAM-SHA-256\$%'"

    assert_value \
        "Host authentication rules require SCRAM" \
        "t" \
        "SELECT count(*) > 0
             AND bool_and(
                 auth_method = 'scram-sha-256'
                 AND error IS NULL
             )
         FROM pg_hba_file_rules
         WHERE type LIKE 'host%'"

    unset PASSWORD
}

# ============================================================
# Main execution
# ============================================================

section "WSO2 DATABASE SECURITY VALIDATION"

verify_runtime \
    "IDENTITY DATABASE SECURITY" \
    "$WSO2_IDENTITY_DB_USERNAME" \
    "$WSO2_IDENTITY_DB_PASSWORD" \
    "$WSO2_IDENTITY_DB_NAME" \
    "$WSO2_SHARED_DB_NAME" \
    "$IDENTITY_OWNER"

verify_runtime \
    "SHARED DATABASE SECURITY" \
    "$WSO2_SHARED_DB_USERNAME" \
    "$WSO2_SHARED_DB_PASSWORD" \
    "$WSO2_SHARED_DB_NAME" \
    "$WSO2_IDENTITY_DB_NAME" \
    "$SHARED_OWNER"

verify_authentication

# ============================================================
# Final result
# ============================================================

TOTAL=$((PASSED + FAILED))
EXPECTED_TOTAL=35

section "SECURITY TEST SUMMARY"

printf 'Expected    : %s\n' "$EXPECTED_TOTAL"
printf 'Total tests : %s\n' "$TOTAL"
printf 'Passed      : %s\n' "$PASSED"
printf 'Failed      : %s\n' "$FAILED"

if [ "$TOTAL" -ne "$EXPECTED_TOTAL" ]; then
    printf '\n[ERROR] Unexpected security assertion count\n' >&2
    exit 1
fi

if [ "$FAILED" -ne 0 ]; then
    printf '\n[ERROR] Database security validation failed\n' >&2
    exit 1
fi

printf '\n[OK] All database security tests passed\n'
