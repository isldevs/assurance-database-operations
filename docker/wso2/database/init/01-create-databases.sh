
#!/bin/sh

set -eu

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
    name="$1"
    value="$2"

    printf '%s\n' "$value" |
        grep -Eq '^[a-z][a-z0-9_]{0,62}$' ||
        fail "Invalid PostgreSQL identifier: $name"
}

validate_password() {
    name="$1"
    value="$2"

    printf '%s\n' "$value" |
        grep -Eq '^[a-f0-9]{64}$' ||
        fail "Invalid generated password format: $name"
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

IDENTITY_OWNER="wso2_identity_owner"
SHARED_OWNER="wso2_shared_owner"

validate_identifier "POSTGRES_USER" "$POSTGRES_USER"

validate_identifier \
    "WSO2_IDENTITY_DB_NAME" "$WSO2_IDENTITY_DB_NAME"

validate_identifier \
    "WSO2_IDENTITY_DB_USERNAME" "$WSO2_IDENTITY_DB_USERNAME"

validate_identifier \
    "WSO2_SHARED_DB_NAME" "$WSO2_SHARED_DB_NAME"

validate_identifier \
    "WSO2_SHARED_DB_USERNAME" "$WSO2_SHARED_DB_USERNAME"

validate_password \
    "POSTGRES_PASSWORD" "$POSTGRES_PASSWORD"

validate_password \
    "WSO2_IDENTITY_DB_PASSWORD" "$WSO2_IDENTITY_DB_PASSWORD"

validate_password \
    "WSO2_SHARED_DB_PASSWORD" "$WSO2_SHARED_DB_PASSWORD"

[ "$WSO2_IDENTITY_DB_NAME" != "$WSO2_SHARED_DB_NAME" ] ||
    fail "Identity and shared databases must be different"

for database in "$WSO2_IDENTITY_DB_NAME" "$WSO2_SHARED_DB_NAME"; do
    case "$database" in
        postgres|template0|template1)
            fail "Reserved database name: $database"
            ;;
    esac
done

ROLE_COUNT="$(
    printf '%s\n' \
        "$POSTGRES_USER" \
        "$IDENTITY_OWNER" \
        "$SHARED_OWNER" \
        "$WSO2_IDENTITY_DB_USERNAME" \
        "$WSO2_SHARED_DB_USERNAME" |
        sort -u |
        wc -l
)"

[ "$ROLE_COUNT" -eq 5 ] ||
    fail "Database roles must be unique"

[ "$POSTGRES_PASSWORD" != "$WSO2_IDENTITY_DB_PASSWORD" ] ||
    fail "Administrator and identity passwords must be different"

[ "$POSTGRES_PASSWORD" != "$WSO2_SHARED_DB_PASSWORD" ] ||
    fail "Administrator and shared passwords must be different"

[ "$WSO2_IDENTITY_DB_PASSWORD" != "$WSO2_SHARED_DB_PASSWORD" ] ||
    fail "Identity and shared passwords must be different"

success "IAM database configuration validated"

export IDENTITY_OWNER
export SHARED_OWNER

export PGPASSWORD="$POSTGRES_PASSWORD"

info "Creating database owners and runtime accounts"

psql \
    --no-psqlrc \
    --no-password \
    --username="$POSTGRES_USER" \
    --dbname=postgres \
    --set=ON_ERROR_STOP=1 <<'SQL'

\getenv identity_owner IDENTITY_OWNER
\getenv shared_owner SHARED_OWNER

\getenv identity_user WSO2_IDENTITY_DB_USERNAME
\getenv identity_password WSO2_IDENTITY_DB_PASSWORD

\getenv shared_user WSO2_SHARED_DB_USERNAME
\getenv shared_password WSO2_SHARED_DB_PASSWORD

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

\getenv identity_owner IDENTITY_OWNER
\getenv shared_owner SHARED_OWNER

\getenv identity_user WSO2_IDENTITY_DB_USERNAME
\getenv shared_user WSO2_SHARED_DB_USERNAME

CREATE DATABASE :"identity_db"
    OWNER :"identity_owner"
    ENCODING 'UTF8'
    TEMPLATE template0;

CREATE DATABASE :"shared_db"
    OWNER :"shared_owner"
    ENCODING 'UTF8'
    TEMPLATE template0;

REVOKE ALL PRIVILEGES
    ON DATABASE :"identity_db"
    FROM PUBLIC;

REVOKE ALL PRIVILEGES
    ON DATABASE :"shared_db"
    FROM PUBLIC;

REVOKE CONNECT ON DATABASE postgres FROM PUBLIC;
REVOKE CONNECT ON DATABASE template0 FROM PUBLIC;
REVOKE CONNECT ON DATABASE template1 FROM PUBLIC;

GRANT CONNECT
    ON DATABASE :"identity_db"
    TO :"identity_user";

GRANT CONNECT
    ON DATABASE :"shared_db"
    TO :"shared_user";

SQL

unset PGPASSWORD

success "Identity database created"
success "Shared database created"
success "Cross-database access restricted"
success "IAM database creation completed"
