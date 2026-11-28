
#!/bin/sh

set -eu

IDENTITY_OWNER="wso2_identity_owner"
SHARED_OWNER="wso2_shared_owner"

info() {
    printf '[INFO] %s\n' "$1"
}

success() {
    printf '[OK] %s\n' "$1"
}

: "${POSTGRES_USER:?POSTGRES_USER is required}"
: "${POSTGRES_PASSWORD:?POSTGRES_PASSWORD is required}"

: "${WSO2_IDENTITY_DB_NAME:?Identity database name is required}"
: "${WSO2_IDENTITY_DB_USERNAME:?Identity database username is required}"

: "${WSO2_SHARED_DB_NAME:?Shared database name is required}"
: "${WSO2_SHARED_DB_USERNAME:?Shared database username is required}"

export PGPASSWORD="$POSTGRES_PASSWORD"

trap 'unset PGPASSWORD' EXIT

configure_permissions() {
    database="$1"
    owner="$2"
    runtime_user="$3"

    info "Configuring permissions for database: $database"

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

\getenv schema_owner SCHEMA_OWNER
\getenv runtime_user RUNTIME_USER

-- Remove public schema access.
REVOKE ALL ON SCHEMA public FROM PUBLIC;

-- Remove public object privileges.
REVOKE ALL PRIVILEGES
    ON ALL TABLES IN SCHEMA public
    FROM PUBLIC;

REVOKE ALL PRIVILEGES
    ON ALL SEQUENCES IN SCHEMA public
    FROM PUBLIC;

REVOKE ALL PRIVILEGES
    ON ALL ROUTINES IN SCHEMA public
    FROM PUBLIC;

-- Reset runtime permissions before applying grants.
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
GRANT USAGE ON SCHEMA public
    TO :"runtime_user";

-- Allow standard application DML operations.
GRANT SELECT, INSERT, UPDATE, DELETE
    ON ALL TABLES IN SCHEMA public
    TO :"runtime_user";

-- Allow generated identifiers.
GRANT USAGE, SELECT
    ON ALL SEQUENCES IN SCHEMA public
    TO :"runtime_user";

-- Configure permissions for future owner-created tables.
ALTER DEFAULT PRIVILEGES
    FOR ROLE :"schema_owner"
    IN SCHEMA public
    GRANT SELECT, INSERT, UPDATE, DELETE
    ON TABLES TO :"runtime_user";

-- Configure permissions for future owner-created sequences.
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

success "Runtime schema access configured"
success "Runtime table permissions configured"
success "Runtime sequence permissions configured"
success "Default object privileges configured"
success "Public object access restricted"
success "IAM database permission configuration completed"
