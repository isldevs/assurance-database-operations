#!/bin/sh

set -eu

export LC_ALL=C

# Remove inherited PostgreSQL connection overrides.

unset PGHOSTADDR
unset PGDATABASE
unset PGUSER
unset PGSERVICE
unset PGSERVICEFILE
unset PGSYSCONFDIR
unset PGPASSWORD

# Remove inherited PostgreSQL session configuration.

unset PGOPTIONS
unset PGDATESTYLE
unset PGGEQO

# Remove inherited TLS and GSS configuration.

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

# Establish deterministic local connection settings.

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
export PGAPPNAME=dbops-wso2-migration-001

MIGRATION_VERSION="001"
SOURCE_MARKER="WSO2_IS_7.3.0"
TARGET_MARKER="WSO2_IS_7.3.0_SCHEMA_V2"

IDENTITY_OWNER="wso2_identity_owner"
SHARED_OWNER="wso2_shared_owner"
AGENT_OWNER="wso2_agent_owner"

SCHEMA_DIRECTORY="/opt/wso2/database/schemas"

AGENT_SCHEMA_SHA256="23c3394e6168871a5528e15ac3abc122873bb7a62d48a5aaabe393547009eab1"

LOCK_ACQUIRED=0

EXECUTION_MODE=""
MARKER_STATE=""

# Verification state is local to the current migration execution.

V1_VERIFICATION_COMPLETED=0
VERIFICATION_COMPLETED=0

MARKER_TEMP_FILE=""

V1_VERIFICATION_SCRIPT="/opt/wso2/database/migrations/verify-v1-security.sh"

VERIFICATION_SCRIPT="/opt/wso2/database/init/04-verify-initialization.sh"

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

cleanup() {
    unset PGPASSWORD

    if [ -n "$MARKER_TEMP_FILE" ]; then
        rm -f -- "$MARKER_TEMP_FILE" ||
            printf '%s\n' \
                '[ERROR] Unable to remove temporary marker' >&2
    fi

    if [ "$LOCK_ACQUIRED" -eq 1 ]; then
        if ! rmdir "$MIGRATION_LOCK"; then
            printf '%s\n' \
                '[ERROR] Unable to release migration lock' >&2
            exit 1
        fi
    fi
}

validate_execution_mode() {
    [ "$#" -eq 1 ] ||
        fail "Exactly one execution mode is required"

    case "$1" in
        --preflight-only)
            EXECUTION_MODE="preflight-only"
            ;;
        --apply)
            EXECUTION_MODE="apply"
            ;;
        *)
            fail "Unsupported migration execution mode"
            ;;
    esac

    success "Migration execution mode verified: $EXECUTION_MODE"
}

validate_identifier() {
    label="$1"
    value="$2"

    case "$value" in
        ""|*[!a-z0-9_]*)
            fail "Invalid identifier: $label"
            ;;
    esac

    printf '%s\n' "$value" |
        grep -Eq '^[a-z][a-z0-9_]{0,62}$' ||
        fail "Invalid identifier: $label"
}

validate_database_name() {
    validate_identifier "$1" "$2"

    case "$2" in
        postgres|template0|template1)
            fail "Reserved database name: $1"
            ;;
    esac
}

validate_role_name() {
    validate_identifier "$1" "$2"

    case "$2" in
        pg_*)
            fail "Reserved PostgreSQL role name: $1"
            ;;
    esac
}

validate_password() {
    label="$1"
    value="$2"

    case "$value" in
        ""|*[!a-f0-9]*)
            fail "Invalid password format: $label"
            ;;
    esac

    [ "${#value}" -eq 64 ] ||
        fail "Invalid password length: $label"

    unset value
}

validate_environment() {
    info "Validating migration environment"

    : "${PGDATA:?PGDATA is required}"
    : "${POSTGRES_USER:?POSTGRES_USER is required}"
    : "${POSTGRES_PASSWORD:?POSTGRES_PASSWORD is required}"

    : "${WSO2_IDENTITY_DB_NAME:?Identity database is required}"
    : "${WSO2_IDENTITY_DB_USERNAME:?Identity username is required}"
    : "${WSO2_IDENTITY_DB_PASSWORD:?Identity password is required}"

    : "${WSO2_SHARED_DB_NAME:?Shared database is required}"
    : "${WSO2_SHARED_DB_USERNAME:?Shared username is required}"
    : "${WSO2_SHARED_DB_PASSWORD:?Shared password is required}"

    : "${WSO2_AGENT_DB_NAME:?Agent database is required}"
    : "${WSO2_AGENT_DB_USERNAME:?Agent username is required}"
    : "${WSO2_AGENT_DB_PASSWORD:?Agent password is required}"

    validate_database_name \
        "Identity database" \
        "$WSO2_IDENTITY_DB_NAME"

    validate_database_name \
        "Shared database" \
        "$WSO2_SHARED_DB_NAME"

    validate_database_name \
        "Agent database" \
        "$WSO2_AGENT_DB_NAME"

    validate_role_name \
        "PostgreSQL administrator" \
        "$POSTGRES_USER"

    validate_role_name \
        "Identity runtime role" \
        "$WSO2_IDENTITY_DB_USERNAME"

    validate_role_name \
        "Shared runtime role" \
        "$WSO2_SHARED_DB_USERNAME"

    validate_role_name \
        "Agent runtime role" \
        "$WSO2_AGENT_DB_USERNAME"

    validate_role_name "Identity owner" "$IDENTITY_OWNER"
    validate_role_name "Shared owner" "$SHARED_OWNER"
    validate_role_name "Agent owner" "$AGENT_OWNER"

    database_count="$(
        printf '%s\n' \
            "$WSO2_IDENTITY_DB_NAME" \
            "$WSO2_SHARED_DB_NAME" \
            "$WSO2_AGENT_DB_NAME" |
            sort -u |
            wc -l |
            tr -d '[:space:]'
    )"

    [ "$database_count" -eq 3 ] ||
        fail "IAM database names must be unique"

    role_count="$(
        printf '%s\n' \
            "$POSTGRES_USER" \
            "$IDENTITY_OWNER" \
            "$SHARED_OWNER" \
            "$AGENT_OWNER" \
            "$WSO2_IDENTITY_DB_USERNAME" \
            "$WSO2_SHARED_DB_USERNAME" \
            "$WSO2_AGENT_DB_USERNAME" |
            sort -u |
            wc -l |
            tr -d '[:space:]'
    )"

    [ "$role_count" -eq 7 ] ||
        fail "IAM role names must be unique"

    validate_password \
        "PostgreSQL administrator" \
        "$POSTGRES_PASSWORD"

    validate_password \
        "Identity runtime role" \
        "$WSO2_IDENTITY_DB_PASSWORD"

    validate_password \
        "Shared runtime role" \
        "$WSO2_SHARED_DB_PASSWORD"

    validate_password \
        "Agent runtime role" \
        "$WSO2_AGENT_DB_PASSWORD"

    if [ "$POSTGRES_PASSWORD" = "$WSO2_IDENTITY_DB_PASSWORD" ] ||
       [ "$POSTGRES_PASSWORD" = "$WSO2_SHARED_DB_PASSWORD" ] ||
       [ "$POSTGRES_PASSWORD" = "$WSO2_AGENT_DB_PASSWORD" ] ||
       [ "$WSO2_IDENTITY_DB_PASSWORD" = "$WSO2_SHARED_DB_PASSWORD" ] ||
       [ "$WSO2_IDENTITY_DB_PASSWORD" = "$WSO2_AGENT_DB_PASSWORD" ] ||
       [ "$WSO2_SHARED_DB_PASSWORD" = "$WSO2_AGENT_DB_PASSWORD" ]; then
        fail "IAM database passwords must be distinct"
    fi

    [ -d "$PGDATA" ] ||
        fail "PostgreSQL data directory not found"

    [ -f "$PGDATA/PG_VERSION" ] ||
        fail "PostgreSQL data directory is not initialized"

    success "Migration environment verified"
}

acquire_migration_lock() {
    info "Acquiring migration lock"

    umask 077

    if ! mkdir "$MIGRATION_LOCK"; then
        fail "Migration lock unavailable; manual inspection required"
    fi

    LOCK_ACQUIRED=1

    success "Migration lock acquired"
}

verify_initialization_marker() {
    info "Verifying initialization marker"

    MARKER_STATE=""

    [ -f "$INITIALIZATION_MARKER" ] ||
        fail "Initialization marker missing"

    [ ! -L "$INITIALIZATION_MARKER" ] ||
        fail "Initialization marker must not be a symbolic link"

    if printf '%s\n' "$SOURCE_MARKER" |
        cmp -s - "$INITIALIZATION_MARKER"; then

        MARKER_STATE="V1"

        success "Schema V1 initialization marker verified"

    elif printf '%s\n' "$TARGET_MARKER" |
        cmp -s - "$INITIALIZATION_MARKER"; then

        MARKER_STATE="V2"

        success "Schema V2 initialization marker verified"

    else
        fail "Unknown initialization marker"
    fi
}

verify_source_marker() {
    verify_initialization_marker

    [ "$MARKER_STATE" = "V1" ] ||
        fail "Schema V1 marker is required for migration"
}

verify_vendor_artifacts() {
    info "Verifying vendor schema artifacts"

    [ -d "$SCHEMA_DIRECTORY" ] ||
        fail "Vendor schema directory missing"

    for artifact in \
        agent.sql \
        consent.sql \
        identity.sql \
        shared.sql \
        SHA256SUMS.sha256
    do
        [ -f "$SCHEMA_DIRECTORY/$artifact" ] ||
            fail "Vendor artifact missing: $artifact"

        [ ! -L "$SCHEMA_DIRECTORY/$artifact" ] ||
            fail "Vendor artifact must not be a symbolic link: $artifact"

        [ -s "$SCHEMA_DIRECTORY/$artifact" ] ||
            fail "Vendor artifact empty: $artifact"
    done

    (
        cd "$SCHEMA_DIRECTORY" || exit 1

        sha256sum --check --strict SHA256SUMS.sha256 ||
            exit 1

        printf '%s  %s\n' \
            "$AGENT_SCHEMA_SHA256" \
            "agent.sql" |
            sha256sum --check --strict - ||
            exit 1

    ) || fail "Vendor schema checksum verification failed"

    success "Vendor schema artifacts verified"
}

verify_cluster_identity() {
    info "Verifying PostgreSQL cluster identity"

    export PGPASSWORD="$POSTGRES_PASSWORD"

    local_control_data="$(
        pg_controldata "$PGDATA"
    )" || fail "Unable to read local PostgreSQL control data"

    local_system_identifier="$(
        printf '%s\n' "$local_control_data" |
            awk -F: '
                $1 == "Database system identifier" {
                    gsub(/[[:space:]]/, "", $2)
                    print $2
                }
            '
    )" || fail "Unable to extract local PostgreSQL cluster identity"

    case "$local_system_identifier" in
        ""|*[!0-9]*)
            fail "Unable to determine local PostgreSQL cluster identity"
            ;;
    esac

    server_system_identifier="$(
        psql \
            --no-psqlrc \
            --no-password \
            --host=127.0.0.1 \
            --port=5432 \
            --username="$POSTGRES_USER" \
            --dbname=postgres \
            --set=ON_ERROR_STOP=1 \
            --tuples-only \
            --no-align \
            --quiet \
            --command="SELECT system_identifier FROM pg_catalog.pg_control_system()"
    )" || fail "Unable to determine server cluster identity"

    case "$server_system_identifier" in
        ""|*[!0-9]*)
            fail "Invalid server PostgreSQL cluster identity"
            ;;
    esac

    [ "$local_system_identifier" = "$server_system_identifier" ] ||
        fail "PostgreSQL cluster identity mismatch"

    server_data_directory="$(
        psql \
            --no-psqlrc \
            --no-password \
            --host=127.0.0.1 \
            --port=5432 \
            --username="$POSTGRES_USER" \
            --dbname=postgres \
            --set=ON_ERROR_STOP=1 \
            --tuples-only \
            --no-align \
            --quiet \
            --command="SHOW data_directory"
    )" || fail "Unable to determine server data directory"

    [ -n "$server_data_directory" ] ||
        fail "Server PostgreSQL data directory is empty"

    local_data_directory="$(
        realpath -e -- "$PGDATA"
    )" || fail "Unable to resolve local PostgreSQL data directory"

    resolved_server_data_directory="$(
        realpath -e -- "$server_data_directory"
    )" || fail "Unable to resolve server PostgreSQL data directory"

    [ -n "$local_data_directory" ] ||
        fail "Resolved local PostgreSQL data directory is empty"

    [ -n "$resolved_server_data_directory" ] ||
        fail "Resolved server PostgreSQL data directory is empty"

    [ "$local_data_directory" = "$resolved_server_data_directory" ] ||
        fail "PostgreSQL data directory mismatch"

    unset PGPASSWORD

    success "PostgreSQL cluster identity verified"
}

verify_database_state() {
    info "Verifying PostgreSQL migration eligibility"

    export PGPASSWORD="$POSTGRES_PASSWORD"

    export IDENTITY_OWNER
    export SHARED_OWNER
    export AGENT_OWNER

    psql \
        --no-psqlrc \
        --no-password \
        --host=127.0.0.1 \
        --port=5432 \
        --username="$POSTGRES_USER" \
        --dbname=postgres \
        --set=ON_ERROR_STOP=1 \
        --file=/dev/stdin <<'SQL'

\getenv admin_user POSTGRES_USER
\getenv identity_database WSO2_IDENTITY_DB_NAME
\getenv shared_database WSO2_SHARED_DB_NAME
\getenv agent_database WSO2_AGENT_DB_NAME

\getenv identity_owner IDENTITY_OWNER
\getenv shared_owner SHARED_OWNER
\getenv agent_owner AGENT_OWNER

\getenv identity_user WSO2_IDENTITY_DB_USERNAME
\getenv shared_user WSO2_SHARED_DB_USERNAME
\getenv agent_user WSO2_AGENT_DB_USERNAME

BEGIN READ ONLY;

SET LOCAL statement_timeout = '30s';
SET LOCAL lock_timeout = '5s';
SET LOCAL search_path = pg_catalog;

SELECT (
    current_setting('server_version_num')::integer >= 170000
    AND
    current_setting('server_version_num')::integer < 180000
) AS version_valid
\gset

\if :version_valid
    \echo [OK] PostgreSQL major version verified
\else
    DO $verify$
    BEGIN
        RAISE EXCEPTION 'Unsupported PostgreSQL version';
    END;
    $verify$;
\endif

SELECT EXISTS (
    SELECT 1
      FROM pg_roles
     WHERE rolname = :'admin_user'
       AND rolname = current_user
       AND rolcanlogin
       AND rolsuper
) AS administrator_valid
\gset

\if :administrator_valid
    \echo [OK] Migration administrator verified
\else
    DO $verify$
    BEGIN
        RAISE EXCEPTION 'Invalid migration administrator';
    END;
    $verify$;
\endif

SELECT (
    SELECT COUNT(*) = 2
      FROM pg_database d
      JOIN pg_roles r
        ON r.oid = d.datdba
     WHERE d.datallowconn
       AND (
           (
               d.datname = :'identity_database'
               AND r.rolname = :'identity_owner'
           )
           OR
           (
               d.datname = :'shared_database'
               AND r.rolname = :'shared_owner'
           )
       )
) AS existing_databases_valid
\gset

\if :existing_databases_valid
    \echo [OK] Existing database ownership verified
\else
    DO $verify$
    BEGIN
        RAISE EXCEPTION 'Invalid existing IAM database state';
    END;
    $verify$;
\endif

SELECT (
    SELECT COUNT(*) = 2
      FROM pg_roles
     WHERE rolname IN (
         :'identity_owner',
         :'shared_owner'
     )
       AND NOT rolcanlogin
       AND NOT rolsuper
       AND NOT rolcreatedb
       AND NOT rolcreaterole
       AND NOT rolreplication
       AND NOT rolbypassrls
) AS existing_owners_valid
\gset

\if :existing_owners_valid
    \echo [OK] Existing owner roles verified
\else
    DO $verify$
    BEGIN
        RAISE EXCEPTION 'Invalid existing owner roles';
    END;
    $verify$;
\endif

SELECT (
    SELECT COUNT(*) = 2
      FROM pg_roles
     WHERE rolname IN (
         :'identity_user',
         :'shared_user'
     )
       AND rolcanlogin
       AND NOT rolinherit
       AND NOT rolsuper
       AND NOT rolcreatedb
       AND NOT rolcreaterole
       AND NOT rolreplication
       AND NOT rolbypassrls
) AS existing_runtime_roles_valid
\gset

\if :existing_runtime_roles_valid
    \echo [OK] Existing runtime roles verified
\else
    DO $verify$
    BEGIN
        RAISE EXCEPTION 'Invalid existing runtime roles';
    END;
    $verify$;
\endif

SELECT NOT EXISTS (
    SELECT 1
      FROM pg_auth_members m
      JOIN pg_roles r
        ON r.oid = m.member
     WHERE r.rolname IN (
         :'identity_owner',
         :'shared_owner',
         :'identity_user',
         :'shared_user'
     )
) AS existing_memberships_valid
\gset

\if :existing_memberships_valid
    \echo [OK] Existing role memberships verified
\else
    DO $verify$
    BEGIN
        RAISE EXCEPTION 'Unexpected IAM role membership';
    END;
    $verify$;
\endif

SELECT NOT EXISTS (
    SELECT 1
      FROM pg_database
     WHERE datname = :'agent_database'
) AS agent_database_absent
\gset

\if :agent_database_absent
    \echo [OK] Agent database does not exist
\else
    DO $verify$
    BEGIN
        RAISE EXCEPTION
            'Agent database already exists; recovery required';
    END;
    $verify$;
\endif

SELECT NOT EXISTS (
    SELECT 1
      FROM pg_roles
     WHERE rolname IN (
         :'agent_owner',
         :'agent_user'
     )
) AS agent_roles_absent
\gset

\if :agent_roles_absent
    \echo [OK] Agent roles do not exist
\else
    DO $verify$
    BEGIN
        RAISE EXCEPTION
            'Agent roles already exist; recovery required';
    END;
    $verify$;
\endif

COMMIT;

SQL

    unset PGPASSWORD

    success "PostgreSQL migration eligibility verified"
}

create_agent_roles() {
    info "Creating dedicated AgentIdentity roles"

    export PGPASSWORD="$POSTGRES_PASSWORD"
    export AGENT_OWNER

    psql \
        --no-psqlrc \
        --no-password \
        --host=127.0.0.1 \
        --port=5432 \
        --username="$POSTGRES_USER" \
        --dbname=postgres \
        --set=ON_ERROR_STOP=1 \
        --single-transaction \
        --file=/dev/stdin <<'SQL'

\getenv agent_owner AGENT_OWNER
\getenv agent_user WSO2_AGENT_DB_USERNAME
\getenv agent_password WSO2_AGENT_DB_PASSWORD

SET LOCAL statement_timeout = '30s';
SET LOCAL lock_timeout = '5s';
SET LOCAL search_path = pg_catalog;

SET LOCAL password_encryption = 'scram-sha-256';
SET LOCAL log_statement = 'none';
SET LOCAL log_min_error_statement = 'panic';
SET LOCAL log_min_duration_statement = -1;
SET LOCAL log_min_duration_sample = -1;
SET LOCAL log_transaction_sample_rate = 0;

CREATE ROLE :"agent_owner"
    NOLOGIN
    NOINHERIT
    NOSUPERUSER
    NOCREATEDB
    NOCREATEROLE
    NOREPLICATION
    NOBYPASSRLS
    PASSWORD NULL;

CREATE ROLE :"agent_user"
    LOGIN
    NOINHERIT
    NOSUPERUSER
    NOCREATEDB
    NOCREATEROLE
    NOREPLICATION
    NOBYPASSRLS
    PASSWORD :'agent_password';

\unset agent_password

SQL

    unset PGPASSWORD

    success "Dedicated AgentIdentity roles created"
}

create_agent_database() {
    info "Creating dedicated AgentIdentity database"

    export PGPASSWORD="$POSTGRES_PASSWORD"
    export AGENT_OWNER

    psql \
        --no-psqlrc \
        --no-password \
        --host=127.0.0.1 \
        --port=5432 \
        --username="$POSTGRES_USER" \
        --dbname=postgres \
        --set=ON_ERROR_STOP=1 \
        --file=/dev/stdin <<'SQL'

\getenv agent_database WSO2_AGENT_DB_NAME
\getenv agent_owner AGENT_OWNER

SET statement_timeout = '120s';
SET lock_timeout = '10s';
SET search_path = pg_catalog;

CREATE DATABASE :"agent_database"
    WITH
    OWNER = :"agent_owner"
    TEMPLATE = template0
    ENCODING = 'UTF8'
    ALLOW_CONNECTIONS = false;

SQL

    unset PGPASSWORD

    success "AgentIdentity database created with connections disabled"
}

configure_agent_database_access() {
    info "Configuring restricted AgentIdentity database access"

    export PGPASSWORD="$POSTGRES_PASSWORD"

    psql \
        --no-psqlrc \
        --no-password \
        --host=127.0.0.1 \
        --port=5432 \
        --username="$POSTGRES_USER" \
        --dbname=postgres \
        --set=ON_ERROR_STOP=1 \
        --single-transaction \
        --file=/dev/stdin <<'SQL'

\getenv agent_database WSO2_AGENT_DB_NAME
\getenv agent_user WSO2_AGENT_DB_USERNAME
\getenv identity_user WSO2_IDENTITY_DB_USERNAME
\getenv shared_user WSO2_SHARED_DB_USERNAME

SET LOCAL statement_timeout = '30s';
SET LOCAL lock_timeout = '5s';
SET LOCAL search_path = pg_catalog;

REVOKE ALL PRIVILEGES
    ON DATABASE :"agent_database"
    FROM PUBLIC;

REVOKE ALL PRIVILEGES
    ON DATABASE :"agent_database"
    FROM :"agent_user";

REVOKE ALL PRIVILEGES
    ON DATABASE :"agent_database"
    FROM :"identity_user", :"shared_user";

ALTER DATABASE :"agent_database"
    ALLOW_CONNECTIONS true;

SQL

    unset PGPASSWORD

    success "AgentIdentity database restricted to administrative access"
}

initialize_agent_schema() {
    info "Initializing AgentIdentity vendor schema"

    export PGPASSWORD="$POSTGRES_PASSWORD"
    export AGENT_OWNER

    verify_vendor_artifacts

    psql \
        --no-psqlrc \
        --no-password \
        --host=127.0.0.1 \
        --port=5432 \
        --username="$POSTGRES_USER" \
        --dbname="$WSO2_AGENT_DB_NAME" \
        --set=ON_ERROR_STOP=1 \
        --single-transaction \
        --file=/dev/stdin \
        --file="$SCHEMA_DIRECTORY/agent.sql" <<'SQL'

\getenv agent_database WSO2_AGENT_DB_NAME
\getenv agent_owner AGENT_OWNER
\getenv agent_user WSO2_AGENT_DB_USERNAME
\getenv identity_user WSO2_IDENTITY_DB_USERNAME
\getenv shared_user WSO2_SHARED_DB_USERNAME

SET LOCAL statement_timeout = '120s';
SET LOCAL lock_timeout = '5s';
SET LOCAL search_path = pg_catalog;

SELECT EXISTS (
    SELECT 1
      FROM pg_database d
      JOIN pg_roles r
        ON r.oid = d.datdba
     WHERE d.datname = current_database()
       AND d.datname = :'agent_database'
       AND r.rolname = :'agent_owner'
       AND d.datallowconn
) AS destination_valid
\gset

\if :destination_valid
    \echo [OK] AgentIdentity database destination verified
\else
    DO $verify$
    BEGIN
        RAISE EXCEPTION 'Invalid AgentIdentity database destination';
    END;
    $verify$;
\endif

SELECT (
    NOT has_database_privilege(
        :'agent_user',
        current_database(),
        'CONNECT'
    )
    AND NOT has_database_privilege(
        :'identity_user',
        current_database(),
        'CONNECT'
    )
    AND NOT has_database_privilege(
        :'shared_user',
        current_database(),
        'CONNECT'
    )
) AS runtime_access_restricted
\gset

\if :runtime_access_restricted
    \echo [OK] Runtime database access restricted
\else
    DO $verify$
    BEGIN
        RAISE EXCEPTION 'Unexpected runtime database access';
    END;
    $verify$;
\endif

SELECT (
    EXISTS (
        SELECT 1
          FROM pg_namespace
         WHERE nspname = 'public'
    )
    AND NOT EXISTS (
        SELECT 1
          FROM pg_namespace
         WHERE nspname <> 'public'
           AND nspname <> 'information_schema'
           AND nspname !~ '^pg_'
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
          FROM pg_extension
         WHERE extname <> 'plpgsql'
    )
) AS database_empty
\gset

\if :database_empty
    \echo [OK] AgentIdentity database is empty
\else
    DO $verify$
    BEGIN
        RAISE EXCEPTION
            'AgentIdentity database contains unexpected objects';
    END;
    $verify$;
\endif

REVOKE ALL PRIVILEGES
    ON SCHEMA public
    FROM PUBLIC;

ALTER SCHEMA public
    OWNER TO :"agent_owner";

SET ROLE :"agent_owner";

SET search_path = public, pg_catalog;

SQL

    unset PGPASSWORD

    success "AgentIdentity vendor schema initialized"
}

configure_agent_schema_permissions() {
    info "Configuring AgentIdentity schema permissions"

    export PGPASSWORD="$POSTGRES_PASSWORD"
    export AGENT_OWNER

    psql \
        --no-psqlrc \
        --no-password \
        --host=127.0.0.1 \
        --port=5432 \
        --username="$POSTGRES_USER" \
        --dbname="$WSO2_AGENT_DB_NAME" \
        --set=ON_ERROR_STOP=1 \
        --single-transaction \
        --file=/dev/stdin <<'SQL'

\getenv agent_database WSO2_AGENT_DB_NAME
\getenv agent_owner AGENT_OWNER
\getenv agent_user WSO2_AGENT_DB_USERNAME

SET LOCAL statement_timeout = '30s';
SET LOCAL lock_timeout = '5s';
SET LOCAL search_path = pg_catalog;

SELECT (
    current_database() = :'agent_database'
    AND EXISTS (
        SELECT 1
          FROM pg_database d
          JOIN pg_roles r
            ON r.oid = d.datdba
         WHERE d.datname = current_database()
           AND r.rolname = :'agent_owner'
    )
    AND EXISTS (
        SELECT 1
          FROM pg_namespace n
          JOIN pg_roles r
            ON r.oid = n.nspowner
         WHERE n.nspname = 'public'
           AND r.rolname = :'agent_owner'
    )
) AS ownership_valid
\gset

\if :ownership_valid
    \echo [OK] AgentIdentity database and schema ownership verified
\else
    DO $verify$
    BEGIN
        RAISE EXCEPTION 'Invalid AgentIdentity ownership';
    END;
    $verify$;
\endif

SELECT (
    (
        SELECT array_agg(
            c.relname::text ORDER BY c.relname::text
        )
          FROM pg_class c
          JOIN pg_namespace n
            ON n.oid = c.relnamespace
         WHERE n.nspname = 'public'
           AND c.relkind IN ('r', 'p')
    ) = ARRAY[
        'um_role',
        'um_user',
        'um_user_attribute',
        'um_user_role'
    ]::text[]
    AND
    (
        SELECT array_agg(
            c.relname::text ORDER BY c.relname::text
        )
          FROM pg_class c
          JOIN pg_namespace n
            ON n.oid = c.relnamespace
         WHERE n.nspname = 'public'
           AND c.relkind = 'S'
    ) = ARRAY[
        'um_role_pk_seq',
        'um_user_attribute_pk_seq',
        'um_user_pk_seq',
        'um_user_role_pk_seq'
    ]::text[]
    AND NOT EXISTS (
        SELECT 1
          FROM pg_class c
          JOIN pg_namespace n
            ON n.oid = c.relnamespace
          JOIN pg_roles r
            ON r.oid = c.relowner
         WHERE n.nspname = 'public'
           AND c.relkind IN ('r', 'p', 'S')
           AND r.rolname <> :'agent_owner'
    )
) IS TRUE AS inventory_valid
\gset

\if :inventory_valid
    \echo [OK] AgentIdentity vendor object inventory verified
\else
    DO $verify$
    BEGIN
        RAISE EXCEPTION
            'Invalid AgentIdentity vendor object inventory';
    END;
    $verify$;
\endif

REVOKE ALL PRIVILEGES
    ON SCHEMA public
    FROM PUBLIC, :"agent_user";

REVOKE ALL PRIVILEGES
    ON ALL TABLES IN SCHEMA public
    FROM PUBLIC, :"agent_user";

REVOKE ALL PRIVILEGES
    ON ALL SEQUENCES IN SCHEMA public
    FROM PUBLIC, :"agent_user";

REVOKE ALL PRIVILEGES
    ON ALL ROUTINES IN SCHEMA public
    FROM PUBLIC, :"agent_user";

GRANT USAGE
    ON SCHEMA public
    TO :"agent_user";

GRANT SELECT, INSERT, UPDATE, DELETE
    ON ALL TABLES IN SCHEMA public
    TO :"agent_user";

GRANT USAGE, SELECT
    ON ALL SEQUENCES IN SCHEMA public
    TO :"agent_user";

ALTER DEFAULT PRIVILEGES
    FOR ROLE :"agent_owner"
    IN SCHEMA public
    GRANT SELECT, INSERT, UPDATE, DELETE
    ON TABLES TO :"agent_user";

ALTER DEFAULT PRIVILEGES
    FOR ROLE :"agent_owner"
    IN SCHEMA public
    GRANT USAGE, SELECT
    ON SEQUENCES TO :"agent_user";

ALTER DEFAULT PRIVILEGES
    FOR ROLE :"agent_owner"
    REVOKE EXECUTE ON ROUTINES FROM PUBLIC;

GRANT CONNECT
    ON DATABASE :"agent_database"
    TO :"agent_user";

SQL

    unset PGPASSWORD

    success "AgentIdentity least-privilege permissions configured"
}

verify_v1_database_security() {
    info "Verifying existing Schema V1 database security"

    V1_VERIFICATION_COMPLETED=0

    [ "$LOCK_ACQUIRED" -eq 1 ] ||
        fail "Migration lock is required for V1 security verification"

    verify_source_marker

    [ -f "$V1_VERIFICATION_SCRIPT" ] ||
        fail "V1 security verification script missing"

    [ -r "$V1_VERIFICATION_SCRIPT" ] ||
        fail "V1 security verification script is not readable"

    [ ! -L "$V1_VERIFICATION_SCRIPT" ] ||
        fail "V1 security verification script must not be a symbolic link"

    /bin/sh "$V1_VERIFICATION_SCRIPT" --verify-only ||
        fail "V1 database security verification failed"

    [ "$LOCK_ACQUIRED" -eq 1 ] ||
        fail "Migration lock state changed during V1 verification"

    [ -d "$MIGRATION_LOCK" ] &&
    [ ! -L "$MIGRATION_LOCK" ] ||
        fail "Migration lock directory is invalid after V1 verification"

    verify_source_marker

    V1_VERIFICATION_COMPLETED=1

    success "Existing Schema V1 database security verified"
}

verify_migrated_databases() {
    info "Verifying migrated IAM databases"

    VERIFICATION_COMPLETED=0

    [ "$LOCK_ACQUIRED" -eq 1 ] ||
        fail "Migration lock is required"

    [ -f "$VERIFICATION_SCRIPT" ] ||
        fail "Database verification script missing"

    [ -r "$VERIFICATION_SCRIPT" ] ||
        fail "Database verification script is not readable"

    [ ! -L "$VERIFICATION_SCRIPT" ] ||
        fail "Database verification script must not be a symbolic link"

    verify_initialization_marker

    expected_marker_state="$MARKER_STATE"

    /bin/sh "$VERIFICATION_SCRIPT" --verify-only ||
        fail "Migrated database verification failed"

    verify_initialization_marker

    [ "$MARKER_STATE" = "$expected_marker_state" ] ||
        fail "Initialization marker changed during verification"

    VERIFICATION_COMPLETED=1

    success "All migrated IAM databases verified"
}

publish_migration_marker() {
    info "Publishing Schema V2 initialization marker"

    [ "$EXECUTION_MODE" = "apply" ] ||
        fail "Apply execution mode is required"

    [ "$LOCK_ACQUIRED" -eq 1 ] ||
        fail "Migration lock is required"

    [ "$VERIFICATION_COMPLETED" -eq 1 ] ||
        fail "Migration verification has not completed"

    verify_source_marker

    umask 077

    MARKER_TEMP_FILE="$(
        mktemp "$PGDATA/.wso2-initialized.XXXXXX"
    )" || fail "Unable to create migration marker temporary file"

    printf '%s\n' "$TARGET_MARKER" > "$MARKER_TEMP_FILE"

    chmod 600 "$MARKER_TEMP_FILE"

    printf '%s\n' "$TARGET_MARKER" |
        cmp -s - "$MARKER_TEMP_FILE" ||
        fail "Temporary migration marker verification failed"

    verify_source_marker

    mv -fT -- \
        "$MARKER_TEMP_FILE" \
        "$INITIALIZATION_MARKER"

    MARKER_TEMP_FILE=""

    printf '%s\n' "$TARGET_MARKER" |
        cmp -s - "$INITIALIZATION_MARKER" ||
        fail "Published migration marker verification failed"

    MARKER_STATE="V2"

    success "Schema V2 initialization marker published"
}

apply_migration() {
    [ "$EXECUTION_MODE" = "apply" ] ||
        fail "Apply execution mode is required"

    [ "$LOCK_ACQUIRED" -eq 1 ] ||
        fail "Migration lock is required"

    [ "$V1_VERIFICATION_COMPLETED" -eq 1 ] ||
        fail "V1 database security verification has not completed"

    [ -d "$MIGRATION_LOCK" ] &&
    [ ! -L "$MIGRATION_LOCK" ] ||
        fail "Migration lock directory is invalid"

    verify_source_marker

    # Consume the V1 verification authorization.
    # A subsequent invocation must perform verification again.

    V1_VERIFICATION_COMPLETED=0

    info "Starting migration $MIGRATION_VERSION"

    create_agent_roles

    create_agent_database

    configure_agent_database_access

    initialize_agent_schema

    configure_agent_schema_permissions

    verify_migrated_databases

    publish_migration_marker

    success "Migration $MIGRATION_VERSION completed"
}

main() {
    validate_execution_mode "$@"

    validate_environment

    INITIALIZATION_MARKER="$PGDATA/.wso2-initialized"
    MIGRATION_LOCK="$PGDATA/.wso2-migration-001.lock"

    trap cleanup EXIT
    trap 'exit 129' HUP
    trap 'exit 130' INT
    trap 'exit 143' TERM

    acquire_migration_lock

    verify_initialization_marker

    verify_vendor_artifacts

    verify_cluster_identity

    # Schema V2 is already migrated.
    # Preserve verification-only behavior for both execution modes.

    if [ "$MARKER_STATE" = "V2" ]; then
        info "Schema V2 detected; verifying existing migration"

        verify_migrated_databases

        success "Migration $MIGRATION_VERSION already applied"

        info "No database or marker changes performed"

        return 0
    fi

    # Schema V1 must satisfy both migration eligibility
    # and the complete source database security policy.

    verify_source_marker

    verify_database_state

    verify_v1_database_security

    [ "$V1_VERIFICATION_COMPLETED" -eq 1 ] ||
        fail "V1 database security verification has not completed"

    success "Migration $MIGRATION_VERSION preflight completed"

    if [ "$EXECUTION_MODE" = "preflight-only" ]; then
        info "Preflight-only mode: no database changes performed"

        return 0
    fi

    apply_migration
}

main "$@"
