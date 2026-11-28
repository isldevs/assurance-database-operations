
#!/bin/sh

set -eu

export LC_ALL=C
export PGCONNECT_TIMEOUT=5
export PGOPTIONS="-c default_transaction_read_only=on -c statement_timeout=10000"

: "${POSTGRES_USER:?POSTGRES_USER is required}"
: "${POSTGRES_PASSWORD:?POSTGRES_PASSWORD is required}"

: "${WSO2_IDENTITY_DB_NAME:?Identity database is required}"
: "${WSO2_IDENTITY_DB_USERNAME:?Identity username is required}"
: "${WSO2_IDENTITY_DB_PASSWORD:?Identity password is required}"

: "${WSO2_SHARED_DB_NAME:?Shared database is required}"
: "${WSO2_SHARED_DB_USERNAME:?Shared username is required}"
: "${WSO2_SHARED_DB_PASSWORD:?Shared password is required}"

IDENTITY_OWNER="wso2_identity_owner"
SHARED_OWNER="wso2_shared_owner"

PASSED=0
FAILED=0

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

admin_sql() {
    PGPASSWORD="$POSTGRES_PASSWORD" psql \
        -X \
        -h 127.0.0.1 \
        -p 5432 \
        -U "$POSTGRES_USER" \
        -d "$DATABASE" \
        -w -Atq \
        -v ON_ERROR_STOP=1 \
        -v runtime_user="${RUNTIME_USER:-}" \
        -v owner_user="${OWNER_USER:-}" \
        -v other_database="${OTHER_DATABASE:-}" \
        -v identity_user="$WSO2_IDENTITY_DB_USERNAME" \
        -v shared_user="$WSO2_SHARED_DB_USERNAME"
}

assert_sql() {
    description="$1"
    expected="$2"

    if output=$(admin_sql 2>&1); then
        if [ "$output" = "$expected" ]; then
            pass "$description"
        else
            fail "$description"

            printf 'Expected: %s\nActual: %s\n' \
                "$expected" "$output" >&2
        fi
    else
        fail "$description: SQL execution failed"
        printf '%s\n' "$output" >&2
    fi
}

verify_runtime_authentication() {
    if output=$(
        PGPASSWORD="$RUNTIME_PASSWORD" psql \
            -X \
            -h 127.0.0.1 \
            -p 5432 \
            -U "$RUNTIME_USER" \
            -d "$DATABASE" \
            -w -Atq \
            -v ON_ERROR_STOP=1 \
            -c 'SELECT current_user' 2>&1
    ); then
        if [ "$output" = "$RUNTIME_USER" ]; then
            pass "Runtime authentication verified"
        else
            fail "Unexpected authenticated runtime user"
        fi
    else
        fail "Runtime authentication failed"
        printf '%s\n' "$output" >&2
    fi
}

verify_database() {
    label="$1"
    DATABASE="$2"
    RUNTIME_USER="$3"
    RUNTIME_PASSWORD="$4"
    OWNER_USER="$5"
    OTHER_DATABASE="$6"

    section "$label DATABASE PERMISSIONS"

    assert_sql "Database ownership" "t" <<'SQL'
SELECT pg_get_userbyid(datdba) = :'owner_user'
FROM pg_database
WHERE datname = current_database();
SQL

    assert_sql "Public schema ownership" "t" <<'SQL'
SELECT pg_get_userbyid(nspowner) = :'owner_user'
FROM pg_namespace
WHERE nspname = 'public';
SQL

    assert_sql "Runtime role restrictions" "t" <<'SQL'
SELECT rolcanlogin
       AND NOT rolsuper
       AND NOT rolcreatedb
       AND NOT rolcreaterole
       AND NOT rolreplication
       AND NOT rolbypassrls
       AND NOT rolinherit
FROM pg_roles
WHERE rolname = :'runtime_user';
SQL

    assert_sql "Owner role restrictions" "t" <<'SQL'
SELECT NOT rolcanlogin
       AND NOT rolsuper
       AND NOT rolcreatedb
       AND NOT rolcreaterole
       AND NOT rolreplication
       AND NOT rolbypassrls
FROM pg_roles
WHERE rolname = :'owner_user';
SQL

    assert_sql "No runtime or owner role memberships" "t" <<'SQL'
SELECT NOT EXISTS (
    SELECT 1
    FROM pg_auth_members m
    JOIN pg_roles r ON r.oid = m.member
    WHERE r.rolname IN (:'runtime_user', :'owner_user')
);
SQL

    assert_sql "Own database CONNECT allowed" "t" <<'SQL'
SELECT has_database_privilege(
    :'runtime_user',
    current_database(),
    'CONNECT'
);
SQL

    assert_sql "Cross-database CONNECT denied" "t" <<'SQL'
SELECT NOT has_database_privilege(
    :'runtime_user',
    :'other_database',
    'CONNECT'
);
SQL

    assert_sql "Administrative database CONNECT denied" "t" <<'SQL'
SELECT NOT has_database_privilege(
    :'runtime_user',
    'postgres',
    'CONNECT'
);
SQL

    assert_sql "Template database CONNECT denied" "t" <<'SQL'
SELECT NOT has_database_privilege(
           :'runtime_user',
           'template0',
           'CONNECT'
       )
       AND NOT has_database_privilege(
           :'runtime_user',
           'template1',
           'CONNECT'
       );
SQL

    assert_sql "Database CREATE denied" "t" <<'SQL'
SELECT NOT has_database_privilege(
    :'runtime_user',
    current_database(),
    'CREATE'
);
SQL

    assert_sql "Temporary table creation denied" "t" <<'SQL'
SELECT NOT has_database_privilege(
    :'runtime_user',
    current_database(),
    'TEMPORARY'
);
SQL

    assert_sql "Public schema USAGE allowed" "t" <<'SQL'
SELECT has_schema_privilege(
    :'runtime_user',
    'public',
    'USAGE'
);
SQL

    assert_sql "Public schema CREATE denied" "t" <<'SQL'
SELECT NOT has_schema_privilege(
    :'runtime_user',
    'public',
    'CREATE'
);
SQL

    assert_sql "Vendor tables exist" "t" <<'SQL'
SELECT EXISTS (
    SELECT 1
    FROM pg_class c
    JOIN pg_namespace n ON n.oid = c.relnamespace
    WHERE n.nspname = 'public'
      AND c.relkind IN ('r', 'p')
);
SQL

    assert_sql "All vendor tables have correct ownership" "t" <<'SQL'
SELECT COALESCE(
    bool_and(pg_get_userbyid(c.relowner) = :'owner_user'),
    false
)
FROM pg_class c
JOIN pg_namespace n ON n.oid = c.relnamespace
WHERE n.nspname = 'public'
  AND c.relkind IN ('r', 'p');
SQL

    assert_sql "All required table DML privileges allowed" "t" <<'SQL'
WITH vendor_tables AS MATERIALIZED (
    SELECT c.oid
    FROM pg_class c
    JOIN pg_namespace n ON n.oid = c.relnamespace
    WHERE n.nspname = 'public'
      AND c.relkind IN ('r', 'p')
)
SELECT COALESCE(
    bool_and(
        has_table_privilege(:'runtime_user', oid, 'SELECT')
        AND has_table_privilege(:'runtime_user', oid, 'INSERT')
        AND has_table_privilege(:'runtime_user', oid, 'UPDATE')
        AND has_table_privilege(:'runtime_user', oid, 'DELETE')
    ),
    false
)
FROM vendor_tables;
SQL

    assert_sql "All prohibited table privileges denied" "t" <<'SQL'
WITH vendor_tables AS MATERIALIZED (
    SELECT c.oid
    FROM pg_class c
    JOIN pg_namespace n ON n.oid = c.relnamespace
    WHERE n.nspname = 'public'
      AND c.relkind IN ('r', 'p')
)
SELECT COALESCE(
    bool_and(
        NOT has_table_privilege(:'runtime_user', oid, 'TRUNCATE')
        AND NOT has_table_privilege(:'runtime_user', oid, 'TRIGGER')
        AND NOT has_table_privilege(:'runtime_user', oid, 'REFERENCES')
        AND NOT has_table_privilege(:'runtime_user', oid, 'MAINTAIN')
    ),
    false
)
FROM vendor_tables;
SQL

    assert_sql "All existing sequences have correct ownership" "t" <<'SQL'
SELECT NOT EXISTS (
    SELECT 1
    FROM pg_sequence s
    JOIN pg_class c ON c.oid = s.seqrelid
    JOIN pg_namespace n ON n.oid = c.relnamespace
    WHERE n.nspname = 'public'
      AND pg_get_userbyid(c.relowner) <> :'owner_user'
);
SQL

    assert_sql "Required sequence privileges allowed" "t" <<'SQL'
WITH vendor_sequences AS MATERIALIZED (
    SELECT s.seqrelid AS oid
    FROM pg_sequence s
    JOIN pg_class c ON c.oid = s.seqrelid
    JOIN pg_namespace n ON n.oid = c.relnamespace
    WHERE n.nspname = 'public'
)
SELECT NOT EXISTS (
    SELECT 1
    FROM vendor_sequences
    WHERE NOT has_sequence_privilege(
              :'runtime_user', oid, 'USAGE'
          )
       OR NOT has_sequence_privilege(
              :'runtime_user', oid, 'SELECT'
          )
);
SQL

    assert_sql "Sequence UPDATE privilege denied" "t" <<'SQL'
WITH vendor_sequences AS MATERIALIZED (
    SELECT s.seqrelid AS oid
    FROM pg_sequence s
    JOIN pg_class c ON c.oid = s.seqrelid
    JOIN pg_namespace n ON n.oid = c.relnamespace
    WHERE n.nspname = 'public'
)
SELECT NOT EXISTS (
    SELECT 1
    FROM vendor_sequences
    WHERE has_sequence_privilege(
        :'runtime_user', oid, 'UPDATE'
    )
);
SQL

    verify_runtime_authentication

    unset RUNTIME_PASSWORD
}

verify_database \
    "IDENTITY" \
    "$WSO2_IDENTITY_DB_NAME" \
    "$WSO2_IDENTITY_DB_USERNAME" \
    "$WSO2_IDENTITY_DB_PASSWORD" \
    "$IDENTITY_OWNER" \
    "$WSO2_SHARED_DB_NAME"

verify_database \
    "SHARED" \
    "$WSO2_SHARED_DB_NAME" \
    "$WSO2_SHARED_DB_USERNAME" \
    "$WSO2_SHARED_DB_PASSWORD" \
    "$SHARED_OWNER" \
    "$WSO2_IDENTITY_DB_NAME"

section "AUTHENTICATION SECURITY"

DATABASE="postgres"

assert_sql "SCRAM password encryption enabled" \
    "scram-sha-256" <<'SQL'
SHOW password_encryption;
SQL

assert_sql "Runtime credentials use SCRAM verifiers" "2" <<'SQL'
SELECT count(*)
FROM pg_authid
WHERE rolname IN (:'identity_user', :'shared_user')
  AND rolpassword LIKE 'SCRAM-SHA-256$%';
SQL

assert_sql "Host authentication rules use SCRAM" "t" <<'SQL'
SELECT COALESCE(
    bool_and(
        auth_method = 'scram-sha-256'
        AND error IS NULL
    ),
    false
)
FROM pg_hba_file_rules
WHERE type LIKE 'host%';
SQL

section "RUNTIME PERMISSION SUMMARY"

EXPECTED=45
TOTAL=$((PASSED + FAILED))

printf 'Expected    : %s\n' "$EXPECTED"
printf 'Total tests : %s\n' "$TOTAL"
printf 'Passed      : %s\n' "$PASSED"
printf 'Failed      : %s\n' "$FAILED"

if [ "$TOTAL" -ne "$EXPECTED" ] || [ "$FAILED" -ne 0 ]; then
    printf '\n[ERROR] Runtime permission verification failed\n' >&2
    exit 1
fi

printf '\n[OK] All runtime permission checks passed\n'

exit 0
