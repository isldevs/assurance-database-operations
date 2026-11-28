#!/bin/sh

set -eu

export LC_ALL=C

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

validate_identifier() {
    case "$2" in
        ''|*[!a-z0-9_]*)
            fail "Invalid PostgreSQL identifier: $1"
            ;;
    esac

    printf '%s\n' "$2" |
        grep -Eq '^[a-z][a-z0-9_]{0,62}$' ||
        fail "Invalid PostgreSQL identifier: $1"
}

: "${POSTGRES_USER:?POSTGRES_USER is required}"
: "${POSTGRES_PASSWORD:?POSTGRES_PASSWORD is required}"

: "${WSO2_IDENTITY_DB_NAME:?Identity database name is required}"
: "${WSO2_IDENTITY_DB_USERNAME:?Identity database username is required}"

: "${WSO2_SHARED_DB_NAME:?Shared database name is required}"
: "${WSO2_SHARED_DB_USERNAME:?Shared database username is required}"

: "${WSO2_AGENT_DB_NAME:?Agent database name is required}"
: "${WSO2_AGENT_DB_USERNAME:?Agent database username is required}"

info "Validating database permission configuration"

for database in \
    "$WSO2_IDENTITY_DB_NAME" \
    "$WSO2_SHARED_DB_NAME" \
    "$WSO2_AGENT_DB_NAME"
do
    validate_identifier "IAM database" "$database"

    case "$database" in
        postgres|template0|template1)
            fail "Reserved IAM database name"
            ;;
    esac
done

for role in \
    "$POSTGRES_USER" \
    "$WSO2_IDENTITY_DB_USERNAME" \
    "$WSO2_SHARED_DB_USERNAME" \
    "$WSO2_AGENT_DB_USERNAME"
do
    validate_identifier "IAM role" "$role"

    case "$role" in
        pg_*)
            fail "Reserved PostgreSQL role prefix"
            ;;
    esac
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

ROLE_COUNT="$(
    printf '%s\n' \
        "$POSTGRES_USER" \
        "$IDENTITY_OWNER" \
        "$SHARED_OWNER" \
        "$AGENT_OWNER" \
        "$WSO2_IDENTITY_DB_USERNAME" \
        "$WSO2_SHARED_DB_USERNAME" \
        "$WSO2_AGENT_DB_USERNAME" |
        sort -u |
        wc -l
)"

[ "$ROLE_COUNT" -eq 7 ] ||
    fail "IAM database roles must be unique"

success "Database permission configuration validated"

export PGPASSWORD="$POSTGRES_PASSWORD"

trap 'unset PGPASSWORD' EXIT

configure_permissions() {
    database="$1"
    owner="$2"
    runtime_user="$3"

    info "Configuring permissions for database: $database"

    export EXPECTED_DATABASE="$database"
    export SCHEMA_OWNER="$owner"
    export RUNTIME_USER="$runtime_user"

    psql \
        --no-psqlrc \
        --no-password \
        --username="$POSTGRES_USER" \
        --dbname="$database" \
        --set=ON_ERROR_STOP=1 \
        --single-transaction \
        --file=/dev/stdin <<'SQL'

\getenv expected_database EXPECTED_DATABASE
\getenv schema_owner SCHEMA_OWNER
\getenv runtime_user RUNTIME_USER

-- Verify database and schema ownership.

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
    AND EXISTS (
        SELECT 1
          FROM pg_namespace n
          JOIN pg_roles r
            ON r.oid = n.nspowner
         WHERE n.nspname = 'public'
           AND r.rolname = :'schema_owner'
    )
) AS ownership_valid
\gset

\if :ownership_valid
\else
    DO $$
    BEGIN
        RAISE EXCEPTION
            'Unexpected database or schema ownership';
    END;
    $$;
\endif

-- Verify the dedicated owner role.

SELECT EXISTS (
    SELECT 1
      FROM pg_roles
     WHERE rolname = :'schema_owner'
       AND NOT rolcanlogin
       AND NOT rolsuper
       AND NOT rolcreatedb
       AND NOT rolcreaterole
       AND NOT rolreplication
       AND NOT rolbypassrls
) AS owner_valid
\gset

\if :owner_valid
\else
    DO $$
    BEGIN
        RAISE EXCEPTION
            'Database owner role violates security policy';
    END;
    $$;
\endif

-- Verify the restricted runtime role.

SELECT EXISTS (
    SELECT 1
      FROM pg_roles
     WHERE rolname = :'runtime_user'
       AND rolcanlogin
       AND NOT rolsuper
       AND NOT rolcreatedb
       AND NOT rolcreaterole
       AND NOT rolreplication
       AND NOT rolbypassrls
       AND NOT rolinherit
) AS runtime_valid
\gset

\if :runtime_valid
\else
    DO $$
    BEGIN
        RAISE EXCEPTION
            'Runtime role violates security policy';
    END;
    $$;
\endif

-- Reject unexpected role memberships.

SELECT NOT EXISTS (
    SELECT 1
      FROM pg_auth_members m
      JOIN pg_roles r
        ON r.oid = m.member
     WHERE r.rolname IN (
         :'schema_owner',
         :'runtime_user'
     )
) AS memberships_valid
\gset

\if :memberships_valid
\else
    DO $$
    BEGIN
        RAISE EXCEPTION
            'Unexpected database role membership';
    END;
    $$;
\endif

-- Verify that vendor tables exist and are correctly owned.

SELECT (
    COUNT(*) > 0
    AND COALESCE(
        BOOL_AND(r.rolname = :'schema_owner'),
        FALSE
    )
) AS table_ownership_valid
FROM pg_class c
JOIN pg_namespace n
  ON n.oid = c.relnamespace
JOIN pg_roles r
  ON r.oid = c.relowner
WHERE n.nspname = 'public'
  AND c.relkind IN ('r', 'p')
\gset

\if :table_ownership_valid
\else
    DO $$
    BEGIN
        RAISE EXCEPTION
            'Vendor tables missing or incorrectly owned';
    END;
    $$;
\endif

-- Verify sequence ownership.

SELECT NOT EXISTS (
    SELECT 1
      FROM pg_sequence s
      JOIN pg_class c
        ON c.oid = s.seqrelid
      JOIN pg_namespace n
        ON n.oid = c.relnamespace
      JOIN pg_roles r
        ON r.oid = c.relowner
     WHERE n.nspname = 'public'
       AND r.rolname <> :'schema_owner'
) AS sequence_ownership_valid
\gset

\if :sequence_ownership_valid
\else
    DO $$
    BEGIN
        RAISE EXCEPTION
            'Unexpected sequence ownership';
    END;
    $$;
\endif

-- Remove public database privileges.

REVOKE ALL PRIVILEGES
    ON DATABASE :"expected_database"
    FROM PUBLIC;

-- Reset runtime database privileges.

REVOKE ALL PRIVILEGES
    ON DATABASE :"expected_database"
    FROM :"runtime_user";

GRANT CONNECT
    ON DATABASE :"expected_database"
    TO :"runtime_user";

-- Remove public schema and object privileges.

REVOKE ALL ON SCHEMA public
    FROM PUBLIC;

REVOKE ALL PRIVILEGES
    ON ALL TABLES IN SCHEMA public
    FROM PUBLIC;

REVOKE ALL PRIVILEGES
    ON ALL SEQUENCES IN SCHEMA public
    FROM PUBLIC;

REVOKE ALL PRIVILEGES
    ON ALL ROUTINES IN SCHEMA public
    FROM PUBLIC;

-- Reset runtime schema and object privileges.

REVOKE ALL ON SCHEMA public
    FROM :"runtime_user";

REVOKE ALL PRIVILEGES
    ON ALL TABLES IN SCHEMA public
    FROM :"runtime_user";

REVOKE ALL PRIVILEGES
    ON ALL SEQUENCES IN SCHEMA public
    FROM :"runtime_user";

REVOKE ALL PRIVILEGES
    ON ALL ROUTINES IN SCHEMA public
    FROM :"runtime_user";

-- Allow schema access without object creation.

GRANT USAGE
    ON SCHEMA public
    TO :"runtime_user";

-- Allow standard application DML operations.

GRANT SELECT, INSERT, UPDATE, DELETE
    ON ALL TABLES IN SCHEMA public
    TO :"runtime_user";

-- Allow generated identifiers without sequence modification.

GRANT USAGE, SELECT
    ON ALL SEQUENCES IN SCHEMA public
    TO :"runtime_user";

-- Configure privileges for future owner-created tables.

ALTER DEFAULT PRIVILEGES
    FOR ROLE :"schema_owner"
    IN SCHEMA public
    GRANT SELECT, INSERT, UPDATE, DELETE
    ON TABLES TO :"runtime_user";

-- Configure privileges for future owner-created sequences.

ALTER DEFAULT PRIVILEGES
    FOR ROLE :"schema_owner"
    IN SCHEMA public
    GRANT USAGE, SELECT
    ON SEQUENCES TO :"runtime_user";

-- Prevent default public execution of future routines.

ALTER DEFAULT PRIVILEGES
    FOR ROLE :"schema_owner"
    REVOKE EXECUTE ON ROUTINES FROM PUBLIC;

SQL

    unset EXPECTED_DATABASE
    unset SCHEMA_OWNER
    unset RUNTIME_USER

    success "Permissions configured for database: $database"
}

configure_permissions \
    "$WSO2_IDENTITY_DB_NAME" \
    "$IDENTITY_OWNER" \
    "$WSO2_IDENTITY_DB_USERNAME"

configure_permissions \
    "$WSO2_SHARED_DB_NAME" \
    "$SHARED_OWNER" \
    "$WSO2_SHARED_DB_USERNAME"

configure_permissions \
    "$WSO2_AGENT_DB_NAME" \
    "$AGENT_OWNER" \
    "$WSO2_AGENT_DB_USERNAME"

success "Runtime database access configured"
success "Runtime schema access configured"
success "Runtime table permissions configured"
success "Runtime sequence permissions configured"
success "Default object privileges configured"
success "Public object access restricted"

success "IAM database permission configuration completed"
