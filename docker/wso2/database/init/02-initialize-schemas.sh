
#!/bin/sh

set -eu

SCHEMA_DIRECTORY="/opt/wso2/database/schemas"
CHECKSUM_FILE="SHA256SUMS.sha256"

IDENTITY_OWNER="wso2_identity_owner"
SHARED_OWNER="wso2_shared_owner"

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

initialize_database \
    "$WSO2_IDENTITY_DB_NAME" \
    "$IDENTITY_OWNER" \
    --file="$SCHEMA_DIRECTORY/identity.sql" \
    --file="$SCHEMA_DIRECTORY/consent.sql"

initialize_database \
    "$WSO2_SHARED_DB_NAME" \
    "$SHARED_OWNER" \
    --file="$SCHEMA_DIRECTORY/shared.sql"

success "WSO2 identity schema initialized"
success "WSO2 consent schema initialized"
success "WSO2 shared schema initialized"

info "Agent identity schema execution deferred"

success "WSO2 database schema initialization completed"
