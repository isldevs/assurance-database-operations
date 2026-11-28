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

export PGPORT=5432
export PGCONNECT_TIMEOUT=5
export PGPASSFILE=/dev/null

export PGREQUIREAUTH=scram-sha-256
export PGCHANNELBINDING=disable

export PGTARGETSESSIONATTRS=primary
export PGLOADBALANCEHOSTS=disable

export PGSSLMODE=disable
export PGGSSENCMODE=disable

export PGCLIENTENCODING=UTF8
export PGTZ=UTC
export PGAPPNAME=dbops-wso2-database-verifier

# Verification sessions must remain read-only.

export PGOPTIONS="-c default_transaction_read_only=on -c statement_timeout=30000 -c lock_timeout=5000"

IDENTITY_OWNER="wso2_identity_owner"
SHARED_OWNER="wso2_shared_owner"
AGENT_OWNER="wso2_agent_owner"

MARKER_VERSION="WSO2_IS_7.3.0_SCHEMA_V2"

EXECUTION_MODE="initialize"
MARKER_TEMP_FILE=""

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

validate_execution_mode() {
    case "$#" in
        0)
            EXECUTION_MODE="initialize"
            ;;
        1)
            case "$1" in
                --verify-only)
                    EXECUTION_MODE="verify-only"
                    ;;
                *)
                    fail "Unsupported verification execution mode"
                    ;;
            esac
            ;;
        *)
            fail "Invalid verification arguments"
            ;;
    esac

    info "Verification execution mode: $EXECUTION_MODE"
}

cleanup() {
    unset PGPASSWORD

    if [ -n "$MARKER_TEMP_FILE" ]; then
        rm -f -- "$MARKER_TEMP_FILE"
    fi
}

validate_execution_mode "$@"

# Fresh initialization uses the local PostgreSQL socket.
# Existing database verification uses loopback TCP.

if [ "$EXECUTION_MODE" = "verify-only" ]; then
    export PGHOST=127.0.0.1
else
    export PGHOST=/var/run/postgresql
fi

: "${POSTGRES_USER:?POSTGRES_USER is required}"
: "${POSTGRES_PASSWORD:?POSTGRES_PASSWORD is required}"
: "${PGDATA:?PGDATA is required}"

: "${WSO2_IDENTITY_DB_NAME:?Identity database is required}"
: "${WSO2_IDENTITY_DB_USERNAME:?Identity username is required}"
: "${WSO2_IDENTITY_DB_PASSWORD:?Identity password is required}"

: "${WSO2_SHARED_DB_NAME:?Shared database is required}"
: "${WSO2_SHARED_DB_USERNAME:?Shared username is required}"
: "${WSO2_SHARED_DB_PASSWORD:?Shared password is required}"

: "${WSO2_AGENT_DB_NAME:?Agent database is required}"
: "${WSO2_AGENT_DB_USERNAME:?Agent username is required}"
: "${WSO2_AGENT_DB_PASSWORD:?Agent password is required}"

INITIALIZATION_MARKER="$PGDATA/.wso2-initialized"

if [ "$EXECUTION_MODE" = "initialize" ]; then
    if [ -e "$INITIALIZATION_MARKER" ] ||
       [ -L "$INITIALIZATION_MARKER" ]; then
        fail "Initialization marker already exists"
    fi
fi

export PGPASSWORD="$POSTGRES_PASSWORD"

trap cleanup EXIT
trap 'exit 129' HUP
trap 'exit 130' INT
trap 'exit 143' TERM

verify_database() {
    database="$1"
    owner="$2"
    runtime_user="$3"
    other_database_one="$4"
    other_database_two="$5"

    info "Verifying database security: $database"

    export EXPECTED_DATABASE="$database"
    export SCHEMA_OWNER="$owner"
    export RUNTIME_USER="$runtime_user"
    export OTHER_DATABASE_ONE="$other_database_one"
    export OTHER_DATABASE_TWO="$other_database_two"

    psql \
        --no-psqlrc \
        --no-password \
        --username="$POSTGRES_USER" \
        --dbname="$database" \
        --set=ON_ERROR_STOP=1 \
        --file=/dev/stdin <<'SQL'

\getenv expected_database EXPECTED_DATABASE
\getenv schema_owner SCHEMA_OWNER
\getenv runtime_user RUNTIME_USER
\getenv other_database_one OTHER_DATABASE_ONE
\getenv other_database_two OTHER_DATABASE_TWO

BEGIN READ ONLY;

SET LOCAL statement_timeout = '30s';
SET LOCAL search_path = pg_catalog;

SELECT set_config(
    'dbops.verify.database',
    :'expected_database',
    true
);

SELECT set_config(
    'dbops.verify.owner',
    :'schema_owner',
    true
);

SELECT set_config(
    'dbops.verify.runtime_user',
    :'runtime_user',
    true
);

SELECT set_config(
    'dbops.verify.other_database_one',
    :'other_database_one',
    true
);

SELECT set_config(
    'dbops.verify.other_database_two',
    :'other_database_two',
    true
);

DO $verify$
DECLARE
    database_name text :=
        current_setting('dbops.verify.database');

    owner_name text :=
        current_setting('dbops.verify.owner');

    runtime_name text :=
        current_setting('dbops.verify.runtime_user');

    other_database_one text :=
        current_setting('dbops.verify.other_database_one');

    other_database_two text :=
        current_setting('dbops.verify.other_database_two');

    owner_role pg_roles%ROWTYPE;
    runtime_role pg_roles%ROWTYPE;

    object_record record;
    forbidden_database text;
    privilege_name text;

    table_count bigint := 0;
    sequence_count bigint := 0;

BEGIN
    -- Verify the connected database.

    IF current_database() <> database_name THEN
        RAISE EXCEPTION
            'Unexpected connected database';
    END IF;

    -- Verify role existence.

    SELECT *
      INTO STRICT owner_role
      FROM pg_roles
     WHERE rolname = owner_name;

    SELECT *
      INTO STRICT runtime_role
      FROM pg_roles
     WHERE rolname = runtime_name;

    -- Verify the dedicated owner role.

    IF owner_role.rolcanlogin
       OR owner_role.rolsuper
       OR owner_role.rolcreatedb
       OR owner_role.rolcreaterole
       OR owner_role.rolreplication
       OR owner_role.rolbypassrls
    THEN
        RAISE EXCEPTION
            'Owner role violates security policy: %',
            owner_name;
    END IF;

    -- Verify the restricted runtime role.

    IF NOT runtime_role.rolcanlogin
       OR runtime_role.rolsuper
       OR runtime_role.rolcreatedb
       OR runtime_role.rolcreaterole
       OR runtime_role.rolreplication
       OR runtime_role.rolbypassrls
       OR runtime_role.rolinherit
    THEN
        RAISE EXCEPTION
            'Runtime role violates security policy: %',
            runtime_name;
    END IF;

    -- Verify role membership restrictions.

    IF EXISTS (
        SELECT 1
          FROM pg_auth_members
         WHERE member IN (
             owner_role.oid,
             runtime_role.oid
         )
    ) THEN
        RAISE EXCEPTION
            'Unexpected IAM role membership';
    END IF;

    -- Verify database ownership.

    IF NOT EXISTS (
        SELECT 1
          FROM pg_database
         WHERE datname = database_name
           AND datdba = owner_role.oid
           AND datallowconn
    ) THEN
        RAISE EXCEPTION
            'Unexpected database ownership or connection state';
    END IF;

    -- Verify public schema ownership.

    IF NOT EXISTS (
        SELECT 1
          FROM pg_namespace
         WHERE nspname = 'public'
           AND nspowner = owner_role.oid
    ) THEN
        RAISE EXCEPTION
            'Unexpected public schema ownership';
    END IF;

    -- Verify own database privileges.

    IF NOT has_database_privilege(
        runtime_name,
        database_name,
        'CONNECT'
    ) THEN
        RAISE EXCEPTION
            'Runtime CONNECT privilege missing';
    END IF;

    FOREACH privilege_name IN ARRAY
        ARRAY['CREATE', 'TEMPORARY']
    LOOP
        IF has_database_privilege(
            runtime_name,
            database_name,
            privilege_name
        ) THEN
            RAISE EXCEPTION
                'Prohibited database privilege: %',
                privilege_name;
        END IF;
    END LOOP;

    -- Verify cross-database isolation.

    FOREACH forbidden_database IN ARRAY
        ARRAY[
            other_database_one,
            other_database_two,
            'postgres',
            'template0',
            'template1'
        ]
    LOOP
        IF has_database_privilege(
            runtime_name,
            forbidden_database,
            'CONNECT'
        ) THEN
            RAISE EXCEPTION
                'Unauthorized database CONNECT privilege: %',
                forbidden_database;
        END IF;
    END LOOP;

    -- Verify public schema privileges.

    IF NOT has_schema_privilege(
        runtime_name,
        'public',
        'USAGE'
    ) THEN
        RAISE EXCEPTION
            'Runtime schema USAGE privilege missing';
    END IF;

    IF has_schema_privilege(
        runtime_name,
        'public',
        'CREATE'
    ) THEN
        RAISE EXCEPTION
            'Runtime schema CREATE privilege detected';
    END IF;

    -- Verify all vendor tables.

    FOR object_record IN
        SELECT c.oid,
               c.relname,
               c.relowner
          FROM pg_class c
          JOIN pg_namespace n
            ON n.oid = c.relnamespace
         WHERE n.nspname = 'public'
           AND c.relkind IN ('r', 'p')
    LOOP
        table_count := table_count + 1;

        IF object_record.relowner <> owner_role.oid THEN
            RAISE EXCEPTION
                'Unexpected table ownership: %',
                object_record.relname;
        END IF;

        FOREACH privilege_name IN ARRAY
            ARRAY['SELECT', 'INSERT', 'UPDATE', 'DELETE']
        LOOP
            IF NOT has_table_privilege(
                runtime_name,
                object_record.oid,
                privilege_name
            ) THEN
                RAISE EXCEPTION
                    'Missing table privilege: % on %',
                    privilege_name,
                    object_record.relname;
            END IF;
        END LOOP;

        FOREACH privilege_name IN ARRAY
            ARRAY[
                'TRUNCATE',
                'TRIGGER',
                'REFERENCES',
                'MAINTAIN'
            ]
        LOOP
            IF has_table_privilege(
                runtime_name,
                object_record.oid,
                privilege_name
            ) THEN
                RAISE EXCEPTION
                    'Prohibited table privilege: % on %',
                    privilege_name,
                    object_record.relname;
            END IF;
        END LOOP;
    END LOOP;

    IF table_count = 0 THEN
        RAISE EXCEPTION
            'No vendor tables found';
    END IF;

    -- Verify all vendor sequences.

    FOR object_record IN
        SELECT c.oid,
               c.relname,
               c.relowner
          FROM pg_sequence s
          JOIN pg_class c
            ON c.oid = s.seqrelid
          JOIN pg_namespace n
            ON n.oid = c.relnamespace
         WHERE n.nspname = 'public'
    LOOP
        sequence_count := sequence_count + 1;

        IF object_record.relowner <> owner_role.oid THEN
            RAISE EXCEPTION
                'Unexpected sequence ownership: %',
                object_record.relname;
        END IF;

        FOREACH privilege_name IN ARRAY
            ARRAY['USAGE', 'SELECT']
        LOOP
            IF NOT has_sequence_privilege(
                runtime_name,
                object_record.oid,
                privilege_name
            ) THEN
                RAISE EXCEPTION
                    'Missing sequence privilege: % on %',
                    privilege_name,
                    object_record.relname;
            END IF;
        END LOOP;

        IF has_sequence_privilege(
            runtime_name,
            object_record.oid,
            'UPDATE'
        ) THEN
            RAISE EXCEPTION
                'Prohibited sequence UPDATE privilege: %',
                object_record.relname;
        END IF;
    END LOOP;

    -- Verify application routine restrictions.

    FOR object_record IN
        SELECT p.oid,
               p.proname
          FROM pg_proc p
          JOIN pg_namespace n
            ON n.oid = p.pronamespace
         WHERE n.nspname = 'public'
    LOOP
        IF has_function_privilege(
            runtime_name,
            object_record.oid,
            'EXECUTE'
        ) THEN
            RAISE EXCEPTION
                'Prohibited application routine execution: %',
                object_record.proname;
        END IF;
    END LOOP;

    -- Verify SCRAM password storage without displaying it.

    IF NOT EXISTS (
        SELECT 1
          FROM pg_authid
         WHERE oid = runtime_role.oid
           AND rolpassword LIKE 'SCRAM-SHA-256$%'
    ) THEN
        RAISE EXCEPTION
            'Runtime password is not stored using SCRAM';
    END IF;

    RAISE NOTICE
        'Database verified: %, tables=%, sequences=%',
        database_name,
        table_count,
        sequence_count;
END;
$verify$;

COMMIT;

SQL

    unset EXPECTED_DATABASE
    unset SCHEMA_OWNER
    unset RUNTIME_USER
    unset OTHER_DATABASE_ONE
    unset OTHER_DATABASE_TWO

    success "Database security verified: $database"
}

verify_agent_inventory() {
    info "Verifying AgentIdentity vendor object inventory"

    psql \
        --no-psqlrc \
        --no-password \
        --username="$POSTGRES_USER" \
        --dbname="$WSO2_AGENT_DB_NAME" \
        --set=ON_ERROR_STOP=1 \
        --file=/dev/stdin <<'SQL'

BEGIN READ ONLY;

SET LOCAL statement_timeout = '30s';
SET LOCAL search_path = pg_catalog;

DO $verify$
DECLARE
    object_name text;
    table_count bigint;
    sequence_count bigint;

BEGIN
    FOREACH object_name IN ARRAY
        ARRAY[
            'um_role',
            'um_user',
            'um_user_attribute',
            'um_user_role'
        ]
    LOOP
        IF NOT EXISTS (
            SELECT 1
              FROM pg_class c
              JOIN pg_namespace n
                ON n.oid = c.relnamespace
             WHERE n.nspname = 'public'
               AND c.relname = object_name
               AND c.relkind = 'r'
        ) THEN
            RAISE EXCEPTION
                'Missing AgentIdentity table: %',
                object_name;
        END IF;
    END LOOP;

    FOREACH object_name IN ARRAY
        ARRAY[
            'um_role_pk_seq',
            'um_user_pk_seq',
            'um_user_attribute_pk_seq',
            'um_user_role_pk_seq'
        ]
    LOOP
        IF NOT EXISTS (
            SELECT 1
              FROM pg_class c
              JOIN pg_namespace n
                ON n.oid = c.relnamespace
             WHERE n.nspname = 'public'
               AND c.relname = object_name
               AND c.relkind = 'S'
        ) THEN
            RAISE EXCEPTION
                'Missing AgentIdentity sequence: %',
                object_name;
        END IF;
    END LOOP;

    SELECT COUNT(*)
      INTO table_count
      FROM pg_class c
      JOIN pg_namespace n
        ON n.oid = c.relnamespace
     WHERE n.nspname = 'public'
       AND c.relkind IN ('r', 'p');

    SELECT COUNT(*)
      INTO sequence_count
      FROM pg_class c
      JOIN pg_namespace n
        ON n.oid = c.relnamespace
     WHERE n.nspname = 'public'
       AND c.relkind = 'S';

    IF table_count <> 4 OR sequence_count <> 4 THEN
        RAISE EXCEPTION
            'Unexpected AgentIdentity object inventory';
    END IF;

    RAISE NOTICE
        'AgentIdentity inventory verified: 4 tables, 4 sequences';
END;
$verify$;

COMMIT;

SQL

    success "AgentIdentity vendor object inventory verified"
}

verify_runtime_authentication() {
    database="$1"
    runtime_user="$2"
    runtime_password="$3"

    info "Verifying runtime authentication: $database"

    if [ "$EXECUTION_MODE" = "verify-only" ]; then
        set -- --host=127.0.0.1 --port=5432
    else
        set -- --host=/var/run/postgresql --port=5432
    fi

    result="$(
        PGPASSWORD="$runtime_password" \
        PGOPTIONS="-c default_transaction_read_only=on -c statement_timeout=10000 -c lock_timeout=5000" \
        psql \
            --no-psqlrc \
            --no-password \
            "$@" \
            --username="$runtime_user" \
            --dbname="$database" \
            --set=ON_ERROR_STOP=1 \
            --tuples-only \
            --no-align \
            --quiet \
            --command="SELECT current_user"
    )" || fail "Runtime authentication failed: $database"

    [ "$result" = "$runtime_user" ] ||
        fail "Unexpected authenticated database user"

    unset runtime_password

    success "Runtime authentication verified: $database"
}

# Verify effective database permissions.

verify_database \
    "$WSO2_IDENTITY_DB_NAME" \
    "$IDENTITY_OWNER" \
    "$WSO2_IDENTITY_DB_USERNAME" \
    "$WSO2_SHARED_DB_NAME" \
    "$WSO2_AGENT_DB_NAME"

verify_database \
    "$WSO2_SHARED_DB_NAME" \
    "$SHARED_OWNER" \
    "$WSO2_SHARED_DB_USERNAME" \
    "$WSO2_IDENTITY_DB_NAME" \
    "$WSO2_AGENT_DB_NAME"

verify_database \
    "$WSO2_AGENT_DB_NAME" \
    "$AGENT_OWNER" \
    "$WSO2_AGENT_DB_USERNAME" \
    "$WSO2_IDENTITY_DB_NAME" \
    "$WSO2_SHARED_DB_NAME"

# Verify the AgentIdentity schema inventory.

verify_agent_inventory

# Verify actual runtime authentication.

verify_runtime_authentication \
    "$WSO2_IDENTITY_DB_NAME" \
    "$WSO2_IDENTITY_DB_USERNAME" \
    "$WSO2_IDENTITY_DB_PASSWORD"

verify_runtime_authentication \
    "$WSO2_SHARED_DB_NAME" \
    "$WSO2_SHARED_DB_USERNAME" \
    "$WSO2_SHARED_DB_PASSWORD"

verify_runtime_authentication \
    "$WSO2_AGENT_DB_NAME" \
    "$WSO2_AGENT_DB_USERNAME" \
    "$WSO2_AGENT_DB_PASSWORD"


success "All IAM database security assertions passed"

if [ "$EXECUTION_MODE" = "verify-only" ]; then
    success "IAM database verification completed"
    info "Verification-only mode: initialization marker preserved"
    exit 0
fi

# Only fresh initialization may publish the marker.

[ "$EXECUTION_MODE" = "initialize" ] ||
    fail "Initialization marker publication is not authorized"

# Publish the initialization marker only after verification.

umask 077

MARKER_TEMP_FILE="$(
    mktemp "$PGDATA/.wso2-initialized.XXXXXX"
)" || fail "Unable to create initialization marker temporary file"

printf '%s\n' "$MARKER_VERSION" > "$MARKER_TEMP_FILE" ||
    fail "Unable to write initialization marker temporary file"

chmod 600 "$MARKER_TEMP_FILE" ||
    fail "Unable to secure initialization marker temporary file"

printf '%s\n' "$MARKER_VERSION" |
    cmp -s - "$MARKER_TEMP_FILE" ||
    fail "Initialization marker temporary file content mismatch"

if [ -e "$INITIALIZATION_MARKER" ] ||
   [ -L "$INITIALIZATION_MARKER" ]; then
    fail "Initialization marker appeared during verification"
fi

mv -fT -- \
    "$MARKER_TEMP_FILE" \
    "$INITIALIZATION_MARKER" ||
    fail "Unable to publish initialization marker"

MARKER_TEMP_FILE=""

printf '%s\n' "$MARKER_VERSION" |
    cmp -s - "$INITIALIZATION_MARKER" ||
    fail "Published initialization marker content mismatch"

success "IAM database initialization marker created"
success "IAM database initialization verified"
