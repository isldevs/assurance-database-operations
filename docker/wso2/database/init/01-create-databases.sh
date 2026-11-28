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

validate_role() {
    validate_identifier "$1" "$2"

    case "$2" in
        pg_*)
            fail "Reserved PostgreSQL role prefix: $1"
            ;;
    esac
}

validate_password() {
    case "$2" in
        ''|*[!a-f0-9]*)
            fail "Invalid generated password format: $1"
            ;;
    esac

    [ "${#2}" -eq 64 ] ||
        fail "Invalid generated password length: $1"
}

info "Validating IAM database configuration"

: "${POSTGRES_USER:?POSTGRES_USER is required}"
: "${POSTGRES_PASSWORD:?POSTGRES_PASSWORD is required}"

: "${WSO2_IDENTITY_DB_NAME:?Identity database name is required}"
: "${WSO2_IDENTITY_DB_USERNAME:?Identity database username is required}"
: "${WSO2_IDENTITY_DB_PASSWORD:?Identity database password is required}"

: "${WSO2_SHARED_DB_NAME:?Shared database name is required}"
: "${WSO2_SHARED_DB_USERNAME:?Shared database username is required}"
: "${WSO2_SHARED_DB_PASSWORD:?Shared database password is required}"

: "${WSO2_AGENT_DB_NAME:?Agent database name is required}"
: "${WSO2_AGENT_DB_USERNAME:?Agent database username is required}"
: "${WSO2_AGENT_DB_PASSWORD:?Agent database password is required}"

validate_role \
    "POSTGRES_USER" "$POSTGRES_USER"

validate_role \
    "WSO2_IDENTITY_DB_USERNAME" "$WSO2_IDENTITY_DB_USERNAME"

validate_role \
    "WSO2_SHARED_DB_USERNAME" "$WSO2_SHARED_DB_USERNAME"

validate_role \
    "WSO2_AGENT_DB_USERNAME" "$WSO2_AGENT_DB_USERNAME"

validate_identifier \
    "WSO2_IDENTITY_DB_NAME" "$WSO2_IDENTITY_DB_NAME"

validate_identifier \
    "WSO2_SHARED_DB_NAME" "$WSO2_SHARED_DB_NAME"

validate_identifier \
    "WSO2_AGENT_DB_NAME" "$WSO2_AGENT_DB_NAME"

validate_password \
    "POSTGRES_PASSWORD" "$POSTGRES_PASSWORD"

validate_password \
    "WSO2_IDENTITY_DB_PASSWORD" "$WSO2_IDENTITY_DB_PASSWORD"

validate_password \
    "WSO2_SHARED_DB_PASSWORD" "$WSO2_SHARED_DB_PASSWORD"

validate_password \
    "WSO2_AGENT_DB_PASSWORD" "$WSO2_AGENT_DB_PASSWORD"

for database in \
    "$WSO2_IDENTITY_DB_NAME" \
    "$WSO2_SHARED_DB_NAME" \
    "$WSO2_AGENT_DB_NAME"
do
    case "$database" in
        postgres|template0|template1)
            fail "Reserved database name: $database"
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

[ "$POSTGRES_PASSWORD" != "$WSO2_IDENTITY_DB_PASSWORD" ] ||
    fail "Administrator and identity passwords must be different"

[ "$POSTGRES_PASSWORD" != "$WSO2_SHARED_DB_PASSWORD" ] ||
    fail "Administrator and shared passwords must be different"

[ "$POSTGRES_PASSWORD" != "$WSO2_AGENT_DB_PASSWORD" ] ||
    fail "Administrator and agent passwords must be different"

[ "$WSO2_IDENTITY_DB_PASSWORD" != "$WSO2_SHARED_DB_PASSWORD" ] ||
    fail "Identity and shared passwords must be different"

[ "$WSO2_IDENTITY_DB_PASSWORD" != "$WSO2_AGENT_DB_PASSWORD" ] ||
    fail "Identity and agent passwords must be different"

[ "$WSO2_SHARED_DB_PASSWORD" != "$WSO2_AGENT_DB_PASSWORD" ] ||
    fail "Shared and agent passwords must be different"

success "IAM database configuration validated"

export IDENTITY_OWNER
export SHARED_OWNER
export AGENT_OWNER

export PGPASSWORD="$POSTGRES_PASSWORD"

trap 'unset PGPASSWORD' EXIT

info "Verifying fresh database initialization preconditions"

psql \
    --no-psqlrc \
    --no-password \
    --username="$POSTGRES_USER" \
    --dbname=postgres \
    --set=ON_ERROR_STOP=1 <<'SQL'

\getenv identity_db WSO2_IDENTITY_DB_NAME
\getenv shared_db WSO2_SHARED_DB_NAME
\getenv agent_db WSO2_AGENT_DB_NAME

\getenv identity_owner IDENTITY_OWNER
\getenv shared_owner SHARED_OWNER
\getenv agent_owner AGENT_OWNER

\getenv identity_user WSO2_IDENTITY_DB_USERNAME
\getenv shared_user WSO2_SHARED_DB_USERNAME
\getenv agent_user WSO2_AGENT_DB_USERNAME

SELECT NOT EXISTS (
    SELECT 1
      FROM pg_database
     WHERE datname IN (
         :'identity_db',
         :'shared_db',
         :'agent_db'
     )
) AS databases_absent
\gset

\if :databases_absent
\else
    DO $$
    BEGIN
        RAISE EXCEPTION
            'Fresh initialization refused: IAM database already exists';
    END;
    $$;
\endif

SELECT NOT EXISTS (
    SELECT 1
      FROM pg_roles
     WHERE rolname IN (
         :'identity_owner',
         :'shared_owner',
         :'agent_owner',
         :'identity_user',
         :'shared_user',
         :'agent_user'
     )
) AS roles_absent
\gset

\if :roles_absent
\else
    DO $$
    BEGIN
        RAISE EXCEPTION
            'Fresh initialization refused: IAM role already exists';
    END;
    $$;
\endif

SQL

success "Fresh database initialization preconditions verified"

info "Creating database owners and runtime accounts"

psql \
    --no-psqlrc \
    --no-password \
    --username="$POSTGRES_USER" \
    --dbname=postgres \
    --set=ON_ERROR_STOP=1 <<'SQL'

\getenv identity_owner IDENTITY_OWNER
\getenv shared_owner SHARED_OWNER
\getenv agent_owner AGENT_OWNER

\getenv identity_user WSO2_IDENTITY_DB_USERNAME
\getenv identity_password WSO2_IDENTITY_DB_PASSWORD

\getenv shared_user WSO2_SHARED_DB_USERNAME
\getenv shared_password WSO2_SHARED_DB_PASSWORD

\getenv agent_user WSO2_AGENT_DB_USERNAME
\getenv agent_password WSO2_AGENT_DB_PASSWORD

SET password_encryption = 'scram-sha-256';
SET log_statement = 'none';
SET log_min_error_statement = 'panic';

BEGIN;

CREATE ROLE :"identity_owner"
    NOLOGIN
    NOSUPERUSER
    NOCREATEDB
    NOCREATEROLE
    NOREPLICATION
    NOBYPASSRLS;

CREATE ROLE :"shared_owner"
    NOLOGIN
    NOSUPERUSER
    NOCREATEDB
    NOCREATEROLE
    NOREPLICATION
    NOBYPASSRLS;

CREATE ROLE :"agent_owner"
    NOLOGIN
    NOSUPERUSER
    NOCREATEDB
    NOCREATEROLE
    NOREPLICATION
    NOBYPASSRLS;

CREATE ROLE :"identity_user"
    LOGIN
    PASSWORD :'identity_password'
    NOSUPERUSER
    NOCREATEDB
    NOCREATEROLE
    NOREPLICATION
    NOBYPASSRLS
    NOINHERIT;

CREATE ROLE :"shared_user"
    LOGIN
    PASSWORD :'shared_password'
    NOSUPERUSER
    NOCREATEDB
    NOCREATEROLE
    NOREPLICATION
    NOBYPASSRLS
    NOINHERIT;

CREATE ROLE :"agent_user"
    LOGIN
    PASSWORD :'agent_password'
    NOSUPERUSER
    NOCREATEDB
    NOCREATEROLE
    NOREPLICATION
    NOBYPASSRLS
    NOINHERIT;

COMMIT;

SQL

success "Database owners and runtime accounts created"

info "Creating isolated IAM databases"

psql \
    --no-psqlrc \
    --no-password \
    --username="$POSTGRES_USER" \
    --dbname=postgres \
    --set=ON_ERROR_STOP=1 <<'SQL'

\getenv identity_db WSO2_IDENTITY_DB_NAME
\getenv shared_db WSO2_SHARED_DB_NAME
\getenv agent_db WSO2_AGENT_DB_NAME

\getenv identity_owner IDENTITY_OWNER
\getenv shared_owner SHARED_OWNER
\getenv agent_owner AGENT_OWNER

\getenv identity_user WSO2_IDENTITY_DB_USERNAME
\getenv shared_user WSO2_SHARED_DB_USERNAME
\getenv agent_user WSO2_AGENT_DB_USERNAME

CREATE DATABASE :"identity_db"
    OWNER :"identity_owner"
    ENCODING 'UTF8'
    TEMPLATE template0
    ALLOW_CONNECTIONS false;

REVOKE ALL PRIVILEGES
    ON DATABASE :"identity_db"
    FROM PUBLIC;

GRANT CONNECT
    ON DATABASE :"identity_db"
    TO :"identity_user";

CREATE DATABASE :"shared_db"
    OWNER :"shared_owner"
    ENCODING 'UTF8'
    TEMPLATE template0
    ALLOW_CONNECTIONS false;

REVOKE ALL PRIVILEGES
    ON DATABASE :"shared_db"
    FROM PUBLIC;

GRANT CONNECT
    ON DATABASE :"shared_db"
    TO :"shared_user";

CREATE DATABASE :"agent_db"
    OWNER :"agent_owner"
    ENCODING 'UTF8'
    TEMPLATE template0
    ALLOW_CONNECTIONS false;

REVOKE ALL PRIVILEGES
    ON DATABASE :"agent_db"
    FROM PUBLIC;

GRANT CONNECT
    ON DATABASE :"agent_db"
    TO :"agent_user";

REVOKE CONNECT ON DATABASE postgres FROM PUBLIC;
REVOKE CONNECT ON DATABASE template0 FROM PUBLIC;
REVOKE CONNECT ON DATABASE template1 FROM PUBLIC;

BEGIN;

ALTER DATABASE :"identity_db"
    ALLOW_CONNECTIONS true;

ALTER DATABASE :"shared_db"
    ALLOW_CONNECTIONS true;

ALTER DATABASE :"agent_db"
    ALLOW_CONNECTIONS true;

COMMIT;

SQL

success "Identity database created"
success "Shared database created"
success "AgentIdentity database created"
success "Cross-database access restricted"
success "IAM database creation completed"
