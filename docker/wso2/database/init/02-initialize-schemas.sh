#!/bin/sh

set -eu

export LC_ALL=C

SCHEMA_DIRECTORY="/opt/wso2/database/schemas"
CHECKSUM_FILE="SHA256SUMS.sha256"

IDENTITY_OWNER="wso2_identity_owner"
SHARED_OWNER="wso2_shared_owner"
AGENT_OWNER="wso2_agent_owner"

info() {
    printf '[INFO] %s\n' "$1"
}

success() {
    printf '[OK] %s\n' "$1"
}

fail() {
    printf '[ERROR] %s\n' "$1" >&2
    exit 1
}

: "${POSTGRES_USER:?POSTGRES_USER is required}"
: "${POSTGRES_PASSWORD:?POSTGRES_PASSWORD is required}"

: "${WSO2_IDENTITY_DB_NAME:?Identity database name is required}"
: "${WSO2_SHARED_DB_NAME:?Shared database name is required}"
: "${WSO2_AGENT_DB_NAME:?Agent database name is required}"

info "Validating IAM database names"

for database in \
    "$WSO2_IDENTITY_DB_NAME" \
    "$WSO2_SHARED_DB_NAME" \
    "$WSO2_AGENT_DB_NAME"
do
    case "$database" in
        ''|*[!a-z0-9_]*)
            fail "Invalid IAM database identifier"
            ;;
        postgres|template0|template1)
            fail "Reserved IAM database name"
            ;;
    esac

    printf '%s\n' "$database" |
        grep -Eq '^[a-z][a-z0-9_]{0,62}$' ||
        fail "Invalid IAM database identifier"
done

DATABASE_COUNT="$(
    printf '%s\n' \
        "$WSO2_IDENTITY_DB_NAME" \
        "$WSO2_SHARED_DB_NAME" \
        "$WSO2_AGENT_DB_NAME" |
        sort -u |
        wc -l
)"

[ "$DATABASE_COUNT" -eq 3 ] ||
    fail "IAM database names must be unique"

success "IAM database names validated"

info "Validating WSO2 database schema artifacts"

[ -d "$SCHEMA_DIRECTORY" ] ||
    fail "Schema directory not found"

for file in \
    "$CHECKSUM_FILE" \
    identity.sql \
    consent.sql \
    shared.sql \
    agent.sql
do
    [ -s "$SCHEMA_DIRECTORY/$file" ] ||
        fail "Missing or empty schema artifact: $file"
done

info "Verifying WSO2 schema checksums"

(
    cd "$SCHEMA_DIRECTORY"

    sha256sum --check --strict "$CHECKSUM_FILE"
) || fail "WSO2 schema checksum verification failed"

success "WSO2 schema checksums verified"

export PGPASSWORD="$POSTGRES_PASSWORD"

trap 'unset PGPASSWORD' EXIT

verify_database_preconditions() {
    database="$1"
    owner="$2"

    info "Verifying schema initialization preconditions: $database"

    export EXPECTED_DATABASE="$database"
    export SCHEMA_OWNER="$owner"

    psql \
        --no-psqlrc \
        --no-password \
        --username="$POSTGRES_USER" \
        --dbname="$database" \
        --set=ON_ERROR_STOP=1 \
        --file=/dev/stdin <<'SQL'

\getenv expected_database EXPECTED_DATABASE
\getenv schema_owner SCHEMA_OWNER

SELECT (
    current_database() = :'expected_database'
    AND EXISTS (
        SELECT 1
          FROM pg_database d
          JOIN pg_roles r
            ON r.oid = d.datdba
         WHERE d.datname = current_database()
           AND r.rolname = :'schema_owner'
    )
) AS valid_database
\gset

\if :valid_database
\else
    DO $$
    BEGIN
        RAISE EXCEPTION
            'Unexpected database name or database owner';
    END;
    $$;
\endif

SELECT (
    EXISTS (
        SELECT 1
          FROM pg_namespace
         WHERE nspname = 'public'
    )
    AND NOT EXISTS (
        SELECT 1
          FROM pg_class c
          JOIN pg_namespace n
            ON n.oid = c.relnamespace
         WHERE n.nspname <> 'information_schema'
           AND n.nspname !~ '^pg_'
    )
    AND NOT EXISTS (
        SELECT 1
          FROM pg_proc p
          JOIN pg_namespace n
            ON n.oid = p.pronamespace
         WHERE n.nspname <> 'information_schema'
           AND n.nspname !~ '^pg_'
    )
    AND NOT EXISTS (
        SELECT 1
          FROM pg_type t
          JOIN pg_namespace n
            ON n.oid = t.typnamespace
         WHERE n.nspname <> 'information_schema'
           AND n.nspname !~ '^pg_'
    )
    AND NOT EXISTS (
        SELECT 1
          FROM pg_namespace
         WHERE nspname NOT IN (
             'public',
             'information_schema'
         )
           AND nspname !~ '^pg_'
    )
    AND NOT EXISTS (
        SELECT 1
          FROM pg_extension
         WHERE extname <> 'plpgsql'
    )
) AS empty_database
\gset

\if :empty_database
\else
    DO $$
    BEGIN
        RAISE EXCEPTION
            'Schema initialization refused: database is not empty';
    END;
    $$;
\endif

SQL

    unset EXPECTED_DATABASE
    unset SCHEMA_OWNER

    success "Database preconditions verified: $database"
}

initialize_database() {
    database="$1"
    owner="$2"

    shift 2

    info "Initializing database: $database"

    export SCHEMA_OWNER="$owner"

    psql \
        --no-psqlrc \
        --no-password \
        --username="$POSTGRES_USER" \
        --dbname="$database" \
        --set=ON_ERROR_STOP=1 \
        --single-transaction \
        --file=/dev/stdin \
        "$@" <<'SQL'

\getenv schema_owner SCHEMA_OWNER

REVOKE ALL ON SCHEMA public FROM PUBLIC;

ALTER SCHEMA public OWNER TO :"schema_owner";

SET ROLE :"schema_owner";

SET search_path TO public, pg_catalog;

SQL

    unset SCHEMA_OWNER

    success "Database initialized: $database"
}

# Verify every target before executing any vendor SQL.

verify_database_preconditions \
    "$WSO2_IDENTITY_DB_NAME" \
    "$IDENTITY_OWNER"

verify_database_preconditions \
    "$WSO2_SHARED_DB_NAME" \
    "$SHARED_OWNER"

verify_database_preconditions \
    "$WSO2_AGENT_DB_NAME" \
    "$AGENT_OWNER"

success "All schema initialization preconditions verified"

# Initialize each database in a separate transaction.

initialize_database \
    "$WSO2_IDENTITY_DB_NAME" \
    "$IDENTITY_OWNER" \
    --file="$SCHEMA_DIRECTORY/identity.sql" \
    --file="$SCHEMA_DIRECTORY/consent.sql"

initialize_database \
    "$WSO2_SHARED_DB_NAME" \
    "$SHARED_OWNER" \
    --file="$SCHEMA_DIRECTORY/shared.sql"

initialize_database \
    "$WSO2_AGENT_DB_NAME" \
    "$AGENT_OWNER" \
    --file="$SCHEMA_DIRECTORY/agent.sql"

success "WSO2 identity schema initialized"
success "WSO2 consent schema initialized"
success "WSO2 shared schema initialized"
success "WSO2 agent identity schema initialized"

success "WSO2 database schema initialization completed"
