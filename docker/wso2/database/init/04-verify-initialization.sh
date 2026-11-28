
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

fail() {
    printf '[ERROR] %s\n' "$1" >&2
    exit 1
}

: "${POSTGRES_USER:?POSTGRES_USER is required}"
: "${POSTGRES_PASSWORD:?POSTGRES_PASSWORD is required}"

: "${WSO2_IDENTITY_DB_NAME:?Identity database name is required}"
: "${WSO2_IDENTITY_DB_USERNAME:?Identity database username is required}"
: "${WSO2_IDENTITY_DB_PASSWORD:?Identity database password is required}"

: "${WSO2_SHARED_DB_NAME:?Shared database name is required}"
: "${WSO2_SHARED_DB_USERNAME:?Shared database username is required}"
: "${WSO2_SHARED_DB_PASSWORD:?Shared database password is required}"

export PGPASSWORD="$POSTGRES_PASSWORD"

trap 'unset PGPASSWORD' EXIT

verify_database() {
    database="$1"
    owner="$2"
    runtime_user="$3"
    other_database="$4"

    info "Verifying database security: $database"

    export SCHEMA_OWNER="$owner"
    export RUNTIME_USER="$runtime_user"
    export OTHER_DATABASE="$other_database"

    psql \
        --no-psqlrc \
        --no-password \
        --username="$POSTGRES_USER" \
        --dbname="$database" \
        --set=ON_ERROR_STOP=1 \
        --file=/dev/stdin <<'SQL'

\getenv schema_owner SCHEMA_OWNER
\getenv runtime_user RUNTIME_USER
\getenv other_database OTHER_DATABASE

BEGIN;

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
    'dbops.verify.other_database',
    :'other_database',
    true
);

DO $verify$
DECLARE
    owner_name text :=
        current_setting('dbops.verify.owner');

    runtime_name text :=
        current_setting('dbops.verify.runtime_user');

    other_database text :=
        current_setting('dbops.verify.other_database');

    owner_role pg_roles%ROWTYPE;
    runtime_role pg_roles%ROWTYPE;

    table_count bigint;
    sequence_count bigint;
    object_record record;

BEGIN
    SELECT *
      INTO STRICT owner_role
      FROM pg_roles
     WHERE rolname = owner_name;

    SELECT *
      INTO STRICT runtime_role
      FROM pg_roles
     WHERE rolname = runtime_name;

    -- Validate owner role.
    IF owner_role.rolcanlogin
        OR owner_role.rolsuper
        OR owner_role.rolcreatedb
        OR owner_role.rolcreaterole
        OR owner_role.rolreplication
        OR owner_role.rolbypassrls
    THEN
        RAISE EXCEPTION
            'Invalid schema owner privileges: %',
            owner_name;
    END IF;

    RAISE NOTICE '[OK] Schema owner role restricted';

    -- Validate runtime role.
    IF NOT runtime_role.rolcanlogin
        OR runtime_role.rolsuper
        OR runtime_role.rolcreatedb
        OR runtime_role.rolcreaterole
        OR runtime_role.rolreplication
        OR runtime_role.rolbypassrls
        OR runtime_role.rolinherit
    THEN
        RAISE EXCEPTION
            'Invalid runtime role privileges: %',
            runtime_name;
    END IF;

    RAISE NOTICE '[OK] Runtime role restricted';

    -- Prevent role escalation.
    IF EXISTS (
        SELECT 1
          FROM pg_auth_members
         WHERE member IN (
             runtime_role.oid,
             owner_role.oid
         )
    ) THEN
        RAISE EXCEPTION
            'Unexpected database role membership';
    END IF;

    RAISE NOTICE '[OK] No unexpected role membership';

    -- Verify database ownership.
    IF NOT EXISTS (
        SELECT 1
          FROM pg_database
         WHERE datname = current_database()
           AND datdba = owner_role.oid
    ) THEN
        RAISE EXCEPTION
            'Invalid database ownership';
    END IF;

    RAISE NOTICE '[OK] Database ownership verified';

    -- Verify schema ownership.
    IF NOT EXISTS (
        SELECT 1
          FROM pg_namespace
         WHERE nspname = 'public'
           AND nspowner = owner_role.oid
    ) THEN
        RAISE EXCEPTION
            'Invalid public schema ownership';
    END IF;

    RAISE NOTICE '[OK] Schema ownership verified';

    -- Verify database access.
    IF NOT has_database_privilege(
        runtime_name,
        current_database(),
        'CONNECT'
    ) THEN
        RAISE EXCEPTION
            'Runtime CONNECT privilege missing';
    END IF;

    IF has_database_privilege(
        runtime_name,
        current_database(),
        'CREATE'
    ) OR has_database_privilege(
        runtime_name,
        current_database(),
        'TEMPORARY'
    ) THEN
        RAISE EXCEPTION
            'Unexpected database creation privileges';
    END IF;

    RAISE NOTICE '[OK] Database privileges verified';

    -- Verify cross-database isolation.
    IF has_database_privilege(
        runtime_name,
        other_database,
        'CONNECT'
    ) OR has_database_privilege(
        runtime_name,
        'postgres',
        'CONNECT'
    ) OR has_database_privilege(
        runtime_name,
        'template1',
        'CONNECT'
    ) OR has_database_privilege(
        runtime_name,
        'template0',
        'CONNECT'
    ) THEN
        RAISE EXCEPTION
            'Unexpected cross-database access';
    END IF;

    RAISE NOTICE '[OK] Cross-database access denied';

    -- Verify schema access.
    IF NOT has_schema_privilege(
        runtime_name,
        'public',
        'USAGE'
    ) OR has_schema_privilege(
        runtime_name,
        'public',
        'CREATE'
    ) THEN
        RAISE EXCEPTION
            'Invalid runtime schema privileges';
    END IF;

    RAISE NOTICE '[OK] Schema creation denied';

    -- Verify table permissions and ownership.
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
        IF object_record.relowner <> owner_role.oid THEN
            RAISE EXCEPTION
                'Invalid table ownership: %',
                object_record.relname;
        END IF;

        IF NOT has_table_privilege(
            runtime_name,
            object_record.oid,
            'SELECT'
        ) OR NOT has_table_privilege(
            runtime_name,
            object_record.oid,
            'INSERT'
        ) OR NOT has_table_privilege(
            runtime_name,
            object_record.oid,
            'UPDATE'
        ) OR NOT has_table_privilege(
            runtime_name,
            object_record.oid,
            'DELETE'
        ) THEN
            RAISE EXCEPTION
                'Missing table privileges: %',
                object_record.relname;
        END IF;

        IF has_table_privilege(
            runtime_name,
            object_record.oid,
            'TRUNCATE'
        ) OR has_table_privilege(
            runtime_name,
            object_record.oid,
            'TRIGGER'
        ) OR has_table_privilege(
            runtime_name,
            object_record.oid,
            'REFERENCES'
        ) OR has_table_privilege(
            runtime_name,
            object_record.oid,
            'MAINTAIN'
        ) THEN
            RAISE EXCEPTION
                'Excessive table privileges: %',
                object_record.relname;
        END IF;
    END LOOP;

    SELECT count(*)
      INTO table_count
      FROM pg_class c
      JOIN pg_namespace n
        ON n.oid = c.relnamespace
     WHERE n.nspname = 'public'
       AND c.relkind IN ('r', 'p');

    IF table_count = 0 THEN
        RAISE EXCEPTION
            'No initialized tables found';
    END IF;

    RAISE NOTICE
        '[OK] Table ownership and privileges: % tables',
        table_count;

    -- Verify sequence permissions and ownership.
    FOR object_record IN
        SELECT c.oid,
               c.relname,
               c.relowner
          FROM pg_class c
          JOIN pg_namespace n
            ON n.oid = c.relnamespace
         WHERE n.nspname = 'public'
           AND c.relkind = 'S'
    LOOP
        IF object_record.relowner <> owner_role.oid THEN
            RAISE EXCEPTION
                'Invalid sequence ownership: %',
                object_record.relname;
        END IF;

        IF NOT has_sequence_privilege(
            runtime_name,
            object_record.oid,
            'USAGE'
        ) OR NOT has_sequence_privilege(
            runtime_name,
            object_record.oid,
            'SELECT'
        ) OR has_sequence_privilege(
            runtime_name,
            object_record.oid,
            'UPDATE'
        ) THEN
            RAISE EXCEPTION
                'Invalid sequence privileges: %',
                object_record.relname;
        END IF;
    END LOOP;

    SELECT count(*)
      INTO sequence_count
      FROM pg_class c
      JOIN pg_namespace n
        ON n.oid = c.relnamespace
     WHERE n.nspname = 'public'
       AND c.relkind = 'S';

    IF sequence_count = 0 THEN
        RAISE EXCEPTION
            'No initialized sequences found';
    END IF;

    RAISE NOTICE
        '[OK] Sequence ownership and privileges: % sequences',
        sequence_count;

END;
$verify$;

ROLLBACK;

SQL

    unset SCHEMA_OWNER
    unset RUNTIME_USER
    unset OTHER_DATABASE

    success "Database security verified: $database"
}

verify_runtime_authentication() {
    database="$1"
    runtime_user="$2"
    runtime_password="$3"

    info "Verifying runtime authentication: $database"

    result="$(
        PGPASSWORD="$runtime_password" \
        psql \
            --no-psqlrc \
            --no-password \
            --username="$runtime_user" \
            --dbname="$database" \
            --set=ON_ERROR_STOP=1 \
            --tuples-only \
            --no-align \
            --command="SELECT current_user"
    )" || fail "Runtime authentication failed: $database"

    [ "$result" = "$runtime_user" ] ||
        fail "Unexpected authenticated database user"

    success "Runtime authentication verified: $database"
}

verify_database \
    "$WSO2_IDENTITY_DB_NAME" \
    "$IDENTITY_OWNER" \
    "$WSO2_IDENTITY_DB_USERNAME" \
    "$WSO2_SHARED_DB_NAME"

verify_database \
    "$WSO2_SHARED_DB_NAME" \
    "$SHARED_OWNER" \
    "$WSO2_SHARED_DB_USERNAME" \
    "$WSO2_IDENTITY_DB_NAME"

verify_runtime_authentication \
    "$WSO2_IDENTITY_DB_NAME" \
    "$WSO2_IDENTITY_DB_USERNAME" \
    "$WSO2_IDENTITY_DB_PASSWORD"

verify_runtime_authentication \
    "$WSO2_SHARED_DB_NAME" \
    "$WSO2_SHARED_DB_USERNAME" \
    "$WSO2_SHARED_DB_PASSWORD"


success "All IAM database security assertions passed"

: "${PGDATA:?PGDATA is required}"

INITIALIZATION_MARKER="$PGDATA/.wso2-initialized"

umask 077

printf '%s\n' "WSO2_IS_7.3.0" \
    > "$INITIALIZATION_MARKER.tmp"

mv -f \
    "$INITIALIZATION_MARKER.tmp" \
    "$INITIALIZATION_MARKER"

success "IAM database initialization marker created"
success "IAM database initialization verified"
