#!/bin/sh

set -eu

export LC_ALL=C

# ============================================================
# PostgreSQL connection environment
# ============================================================

unset PGHOSTADDR
unset PGDATABASE
unset PGUSER
unset PGSERVICE
unset PGSERVICEFILE
unset PGSYSCONFDIR
unset PGPASSWORD

unset PGOPTIONS
unset PGDATESTYLE
unset PGGEQO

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

export PGHOST=127.0.0.1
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
export PGAPPNAME=dbops-wso2-v1-security-verifier

export PGOPTIONS="-c default_transaction_read_only=on -c statement_timeout=30000 -c lock_timeout=5000 -c search_path=pg_catalog"

# ============================================================
# Verification configuration
# ============================================================

SOURCE_MARKER="WSO2_IS_7.3.0"

IDENTITY_OWNER="wso2_identity_owner"
SHARED_OWNER="wso2_shared_owner"
AGENT_OWNER="wso2_agent_owner"

# ============================================================
# Logging and failure handling
# ============================================================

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
    unset runtime_password
}

# ============================================================
# Execution validation
# ============================================================

validate_execution_mode() {
    [ "$#" -eq 1 ] ||
        fail "Exactly one execution argument is required"

    [ "$1" = "--verify-only" ] ||
        fail "Unsupported V1 verification execution mode"
}

validate_identifier() {
    identifier="$1"

    printf '%s\n' "$identifier" |
        grep -Eq '^[a-z][a-z0-9_]{0,62}$' ||
        fail "Invalid PostgreSQL identifier"

    case "$identifier" in
        pg_*)
            fail "Reserved PostgreSQL identifier"
            ;;
    esac

    case "$identifier" in
        postgres|template0|template1)
            fail "Reserved system identifier"
            ;;
    esac
}

validate_password() {
    printf '%s\n' "$1" |
        grep -Eq '^[0-9a-f]{64}$' ||
        fail "Invalid database credential format"
}

validate_environment() {
    : "${PGDATA:?PGDATA is required}"

    : "${POSTGRES_USER:?POSTGRES_USER is required}"
    : "${POSTGRES_PASSWORD:?POSTGRES_PASSWORD is required}"

    : "${WSO2_IDENTITY_DB_NAME:?Identity database is required}"
    : "${WSO2_IDENTITY_DB_USERNAME:?Identity username is required}"
    : "${WSO2_IDENTITY_DB_PASSWORD:?Identity password is required}"

    : "${WSO2_SHARED_DB_NAME:?Shared database is required}"
    : "${WSO2_SHARED_DB_USERNAME:?Shared username is required}"
    : "${WSO2_SHARED_DB_PASSWORD:?Shared password is required}"

    : "${WSO2_AGENT_DB_NAME:?Agent database name is required}"
    : "${WSO2_AGENT_DB_USERNAME:?Agent username is required}"

    validate_identifier "$POSTGRES_USER"

    validate_identifier "$WSO2_IDENTITY_DB_NAME"
    validate_identifier "$WSO2_IDENTITY_DB_USERNAME"

    validate_identifier "$WSO2_SHARED_DB_NAME"
    validate_identifier "$WSO2_SHARED_DB_USERNAME"

    validate_identifier "$WSO2_AGENT_DB_NAME"
    validate_identifier "$WSO2_AGENT_DB_USERNAME"

    validate_password "$POSTGRES_PASSWORD"
    validate_password "$WSO2_IDENTITY_DB_PASSWORD"
    validate_password "$WSO2_SHARED_DB_PASSWORD"

    [ -d "$PGDATA" ] ||
        fail "PostgreSQL data directory is unavailable"

    [ -f "$PGDATA/PG_VERSION" ] ||
        fail "PostgreSQL data directory is invalid"

    database_count="$(
        printf '%s\n' \
            "$WSO2_IDENTITY_DB_NAME" \
            "$WSO2_SHARED_DB_NAME" \
            "$WSO2_AGENT_DB_NAME" |
            sort -u |
            wc -l
    )"

    [ "$database_count" -eq 3 ] ||
        fail "Duplicate IAM database names"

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
            wc -l
    )"

    [ "$role_count" -eq 7 ] ||
        fail "Duplicate IAM role names"

    [ "$POSTGRES_PASSWORD" != "$WSO2_IDENTITY_DB_PASSWORD" ] &&
    [ "$POSTGRES_PASSWORD" != "$WSO2_SHARED_DB_PASSWORD" ] &&
    [ "$WSO2_IDENTITY_DB_PASSWORD" != "$WSO2_SHARED_DB_PASSWORD" ] ||
        fail "Database credential reuse detected"

    success "V1 verification environment validated"
}

verify_source_marker() {
    marker="$PGDATA/.wso2-initialized"

    [ -f "$marker" ] &&
    [ ! -L "$marker" ] ||
        fail "Invalid V1 initialization marker"

    printf '%s\n' "$SOURCE_MARKER" |
        cmp -s - "$marker" ||
        fail "Schema V1 initialization marker is required"
}

verify_migration_lock() {
    lock="$PGDATA/.wso2-migration-001.lock"

    [ -d "$lock" ] &&
    [ ! -L "$lock" ] ||
        fail "Migration lock is required for V1 verification"
}

# ============================================================
# Read-only PostgreSQL client
# ============================================================

admin_sql() {
    target_database="$1"

    shift

    PGPASSWORD="$POSTGRES_PASSWORD" \
        psql \
            --no-psqlrc \
            --no-password \
            --host=127.0.0.1 \
            --port=5432 \
            --username="$POSTGRES_USER" \
            --dbname="$target_database" \
            --set=ON_ERROR_STOP=1 \
            --quiet \
            "$@" \
            --file=/dev/stdin
}

# ============================================================
# Global cluster security
# ============================================================

verify_global_security() {
    info "Verifying V1 cluster security"

    admin_sql postgres \
        --set=admin_user="$POSTGRES_USER" \
        --set=agent_database="$WSO2_AGENT_DB_NAME" \
        --set=agent_owner="$AGENT_OWNER" \
        --set=agent_user="$WSO2_AGENT_DB_USERNAME" <<'SQL' ||
BEGIN READ ONLY;

SET LOCAL statement_timeout = '30s';
SET LOCAL lock_timeout = '5s';
SET LOCAL search_path = pg_catalog;

SELECT set_config('dbops.verify.admin', :'admin_user', true);
SELECT set_config('dbops.verify.agent_database', :'agent_database', true);
SELECT set_config('dbops.verify.agent_owner', :'agent_owner', true);
SELECT set_config('dbops.verify.agent_user', :'agent_user', true);

DO $verify$
BEGIN
    -- V201: PostgreSQL version.

    IF current_setting('server_version_num')::integer
        NOT BETWEEN 170000 AND 179999
    THEN
        RAISE EXCEPTION 'V201: Unsupported PostgreSQL version';
    END IF;

    -- V202: Administrator identity.

    IF current_user <> current_setting('dbops.verify.admin')
       OR NOT EXISTS (
           SELECT 1
           FROM pg_roles
           WHERE rolname = current_user
             AND rolcanlogin
             AND rolsuper
       )
    THEN
        RAISE EXCEPTION 'V202: Invalid administrator identity';
    END IF;

    -- V203: Password encryption.

    IF current_setting('password_encryption') <> 'scram-sha-256'
    THEN
        RAISE EXCEPTION 'V203: Invalid password encryption';
    END IF;

    -- V204: Authentication rules.

    IF EXISTS (
        SELECT 1
        FROM pg_hba_file_rules
        WHERE error IS NOT NULL
    ) OR NOT EXISTS (
        SELECT 1
        FROM pg_hba_file_rules
        WHERE type LIKE 'host%'
    ) OR EXISTS (
        SELECT 1
        FROM pg_hba_file_rules
        WHERE type LIKE 'host%'
          AND auth_method <> 'scram-sha-256'
    )
    THEN
        RAISE EXCEPTION 'V204: Invalid host authentication rules';
    END IF;

    -- V205: Agent database must not exist.

    IF EXISTS (
        SELECT 1
        FROM pg_database
        WHERE datname =
            current_setting('dbops.verify.agent_database')
    )
    THEN
        RAISE EXCEPTION 'V205: Agent database already exists';
    END IF;

    -- V206: Agent owner role must not exist.

    IF EXISTS (
        SELECT 1
        FROM pg_roles
        WHERE rolname =
            current_setting('dbops.verify.agent_owner')
    )
    THEN
        RAISE EXCEPTION 'V206: Agent owner role already exists';
    END IF;

    -- V207: Agent runtime role must not exist.

    IF EXISTS (
        SELECT 1
        FROM pg_roles
        WHERE rolname =
            current_setting('dbops.verify.agent_user')
    )
    THEN
        RAISE EXCEPTION 'V207: Agent runtime role already exists';
    END IF;

    RAISE NOTICE 'V201-V207: Global security verified';
END;
$verify$;

COMMIT;
SQL
        fail "V1 global security verification failed"

    success "V1 global security verified"
}

# ============================================================
# Existing database security
# ============================================================

verify_database() {
    database="$1"
    owner="$2"
    runtime_user="$3"
    other_database="$4"

    info "Verifying V1 database security: $database"

    admin_sql "$database" \
        --set=expected_database="$database" \
        --set=owner_user="$owner" \
        --set=runtime_user="$runtime_user" \
        --set=other_database="$other_database" <<'SQL' ||
BEGIN READ ONLY;

SET LOCAL statement_timeout = '30s';
SET LOCAL lock_timeout = '5s';
SET LOCAL search_path = pg_catalog;

SELECT set_config(
    'dbops.verify.database', :'expected_database', true
);

SELECT set_config(
    'dbops.verify.owner', :'owner_user', true
);

SELECT set_config(
    'dbops.verify.runtime', :'runtime_user', true
);

SELECT set_config(
    'dbops.verify.other_database', :'other_database', true
);

DO $verify$
DECLARE
    database_name text :=
        current_setting('dbops.verify.database');

    owner_name text :=
        current_setting('dbops.verify.owner');

    runtime_name text :=
        current_setting('dbops.verify.runtime');

    other_database_name text :=
        current_setting('dbops.verify.other_database');

    owner_role pg_roles%ROWTYPE;
    runtime_role pg_roles%ROWTYPE;

    public_schema_oid oid;

    object_record record;
    privilege_name text;
    forbidden_database text;

    table_count bigint := 0;
    sequence_count bigint := 0;

    default_acl_type "char";
    required_privileges text[];
    effective_privileges text[];

BEGIN
    -- V101: Connected database.

    IF current_database() <> database_name THEN
        RAISE EXCEPTION 'V101: Unexpected connected database';
    END IF;

    -- V102: Read-only transaction.

    IF current_setting('transaction_read_only') <> 'on' THEN
        RAISE EXCEPTION 'V102: Transaction is not read-only';
    END IF;

    -- V103: Owner role restrictions.

    SELECT *
    INTO STRICT owner_role
    FROM pg_roles
    WHERE rolname = owner_name;

    IF owner_role.rolcanlogin
       OR owner_role.rolsuper
       OR owner_role.rolcreatedb
       OR owner_role.rolcreaterole
       OR owner_role.rolreplication
       OR owner_role.rolbypassrls
    THEN
        RAISE EXCEPTION 'V103: Invalid owner role: %', owner_name;
    END IF;

    -- V104: Runtime role restrictions.

    SELECT *
    INTO STRICT runtime_role
    FROM pg_roles
    WHERE rolname = runtime_name;

    IF NOT runtime_role.rolcanlogin
       OR runtime_role.rolinherit
       OR runtime_role.rolsuper
       OR runtime_role.rolcreatedb
       OR runtime_role.rolcreaterole
       OR runtime_role.rolreplication
       OR runtime_role.rolbypassrls
    THEN
        RAISE EXCEPTION 'V104: Invalid runtime role: %', runtime_name;
    END IF;

    -- V105: No role membership.

    IF EXISTS (
        SELECT 1
        FROM pg_auth_members
        WHERE member IN (owner_role.oid, runtime_role.oid)
           OR roleid IN (owner_role.oid, runtime_role.oid)
    )
    THEN
        RAISE EXCEPTION 'V105: Unexpected IAM role membership';
    END IF;

    -- V106: Database ownership.

    IF NOT EXISTS (
        SELECT 1
        FROM pg_database
        WHERE datname = database_name
          AND datdba = owner_role.oid
          AND datallowconn
    )
    THEN
        RAISE EXCEPTION 'V106: Invalid database ownership';
    END IF;

    -- V107: Own database CONNECT.

    IF NOT has_database_privilege(
        runtime_role.oid, database_name, 'CONNECT'
    )
    THEN
        RAISE EXCEPTION 'V107: Required CONNECT privilege missing';
    END IF;

    -- V108: Foreign database isolation.

    IF has_database_privilege(
        runtime_role.oid, other_database_name, 'CONNECT'
    )
    THEN
        RAISE EXCEPTION 'V108: Foreign database CONNECT granted';
    END IF;

    -- V109: System database isolation.

    FOREACH forbidden_database IN ARRAY
        ARRAY['postgres', 'template0', 'template1']
    LOOP
        IF has_database_privilege(
            runtime_role.oid, forbidden_database, 'CONNECT'
        )
        THEN
            RAISE EXCEPTION
                'V109: System database CONNECT granted: %',
                forbidden_database;
        END IF;
    END LOOP;

    -- V110: Prohibited database privileges.

    IF has_database_privilege(
        runtime_role.oid, database_name, 'CREATE'
    ) OR has_database_privilege(
        runtime_role.oid, database_name, 'TEMPORARY'
    )
    THEN
        RAISE EXCEPTION 'V110: Prohibited database privilege';
    END IF;

    -- V111: Public schema ownership.

    SELECT oid
    INTO STRICT public_schema_oid
    FROM pg_namespace
    WHERE nspname = 'public'
      AND nspowner = owner_role.oid;

    -- V112: Required schema USAGE.

    IF NOT has_schema_privilege(
        runtime_role.oid, public_schema_oid, 'USAGE'
    )
    THEN
        RAISE EXCEPTION 'V112: Schema USAGE privilege missing';
    END IF;

    -- V113: Prohibited schema CREATE.

    IF has_schema_privilege(
        runtime_role.oid, public_schema_oid, 'CREATE'
    )
    THEN
        RAISE EXCEPTION 'V113: Schema CREATE privilege granted';
    END IF;

    -- V114-V117: Vendor table security.

    FOR object_record IN
        SELECT oid, relname, relowner
        FROM pg_class
        WHERE relnamespace = public_schema_oid
          AND relkind IN ('r', 'p')
    LOOP
        table_count := table_count + 1;

        IF object_record.relowner <> owner_role.oid THEN
            RAISE EXCEPTION
                'V115: Invalid table ownership: %',
                object_record.relname;
        END IF;

        FOREACH privilege_name IN ARRAY
            ARRAY['SELECT', 'INSERT', 'UPDATE', 'DELETE']
        LOOP
            IF NOT has_table_privilege(
                runtime_role.oid,
                object_record.oid,
                privilege_name
            ) OR has_table_privilege(
                runtime_role.oid,
                object_record.oid,
                privilege_name || ' WITH GRANT OPTION'
            )
            THEN
                RAISE EXCEPTION
                    'V116: Invalid table privilege: %, %',
                    object_record.relname,
                    privilege_name;
            END IF;
        END LOOP;

        FOREACH privilege_name IN ARRAY
            ARRAY['TRUNCATE', 'TRIGGER', 'REFERENCES', 'MAINTAIN']
        LOOP
            IF has_table_privilege(
                runtime_role.oid,
                object_record.oid,
                privilege_name
            )
            THEN
                RAISE EXCEPTION
                    'V117: Prohibited table privilege: %, %',
                    object_record.relname,
                    privilege_name;
            END IF;
        END LOOP;
    END LOOP;

    IF table_count = 0 THEN
        RAISE EXCEPTION 'V114: Vendor tables are missing';
    END IF;

    -- V118-V120: Sequence security.

    FOR object_record IN
        SELECT c.oid, c.relname, c.relowner
        FROM pg_sequence s
        JOIN pg_class c ON c.oid = s.seqrelid
        WHERE c.relnamespace = public_schema_oid
    LOOP
        sequence_count := sequence_count + 1;

        IF object_record.relowner <> owner_role.oid THEN
            RAISE EXCEPTION
                'V118: Invalid sequence ownership: %',
                object_record.relname;
        END IF;

        FOREACH privilege_name IN ARRAY
            ARRAY['USAGE', 'SELECT']
        LOOP
            IF NOT has_sequence_privilege(
                runtime_role.oid,
                object_record.oid,
                privilege_name
            ) OR has_sequence_privilege(
                runtime_role.oid,
                object_record.oid,
                privilege_name || ' WITH GRANT OPTION'
            )
            THEN
                RAISE EXCEPTION
                    'V119: Invalid sequence privilege: %, %',
                    object_record.relname,
                    privilege_name;
            END IF;
        END LOOP;

        IF has_sequence_privilege(
            runtime_role.oid,
            object_record.oid,
            'UPDATE'
        )
        THEN
            RAISE EXCEPTION
                'V120: Sequence UPDATE granted: %',
                object_record.relname;
        END IF;
    END LOOP;

    -- V121: Unauthorized routine execution.

    FOR object_record IN
        SELECT oid, proname
        FROM pg_proc
        WHERE pronamespace = public_schema_oid
    LOOP
        IF has_function_privilege(
            runtime_role.oid,
            object_record.oid,
            'EXECUTE'
        )
        THEN
            RAISE EXCEPTION
                'V121: Unauthorized routine execution: %',
                object_record.proname;
        END IF;
    END LOOP;

    -- V122-V123: Default table and sequence privileges.
    --
    -- Global defaults and schema-specific grants are additive.
    -- Check their combined effective privileges.

    FOREACH default_acl_type IN ARRAY
        ARRAY['r'::"char", 'S'::"char"]
    LOOP
        IF default_acl_type = 'r' THEN
            required_privileges :=
                ARRAY['DELETE', 'INSERT', 'SELECT', 'UPDATE'];
        ELSE
            required_privileges :=
                ARRAY['SELECT', 'USAGE'];
        END IF;

        SELECT COALESCE(
            array_agg(
                DISTINCT acl.privilege_type
                ORDER BY acl.privilege_type
            ),
            ARRAY[]::text[]
        )
        INTO effective_privileges
        FROM pg_default_acl d
        CROSS JOIN LATERAL aclexplode(d.defaclacl) acl
        WHERE d.defaclrole = owner_role.oid
          AND d.defaclnamespace IN (0, public_schema_oid)
          AND d.defaclobjtype = default_acl_type
          AND acl.grantee = runtime_role.oid;

        IF effective_privileges <> required_privileges THEN
            RAISE EXCEPTION
                'V122/V123: Invalid default privileges: %',
                default_acl_type;
        END IF;

        IF EXISTS (
            SELECT 1
            FROM pg_default_acl d
            CROSS JOIN LATERAL aclexplode(d.defaclacl) acl
            WHERE d.defaclrole = owner_role.oid
              AND d.defaclnamespace IN (0, public_schema_oid)
              AND d.defaclobjtype = default_acl_type
              AND (
                  acl.grantee = 0
                  OR (
                      acl.grantee = runtime_role.oid
                      AND acl.is_grantable
                  )
              )
        )
        THEN
            RAISE EXCEPTION
                'V122/V123: Unsafe default privilege grant';
        END IF;
    END LOOP;

    -- V124: Default routine privileges.
    --
    -- PostgreSQL grants PUBLIC EXECUTE by default.
    -- An explicit global ACL must revoke that privilege.

    IF EXISTS (
        SELECT 1
        FROM aclexplode(
            COALESCE(
                (
                    SELECT defaclacl
                    FROM pg_default_acl
                    WHERE defaclrole = owner_role.oid
                      AND defaclnamespace = 0
                      AND defaclobjtype = 'f'
                ),
                acldefault('f', owner_role.oid)
            )
        ) acl
        WHERE acl.grantee IN (0, runtime_role.oid)
          AND acl.privilege_type = 'EXECUTE'
    ) OR EXISTS (
        SELECT 1
        FROM pg_default_acl d
        CROSS JOIN LATERAL aclexplode(d.defaclacl) acl
        WHERE d.defaclrole = owner_role.oid
          AND d.defaclnamespace = public_schema_oid
          AND d.defaclobjtype = 'f'
          AND acl.grantee IN (0, runtime_role.oid)
          AND acl.privilege_type = 'EXECUTE'
    )
    THEN
        RAISE EXCEPTION 'V124: Unsafe default routine privileges';
    END IF;

    -- V125: SCRAM password verifier.

    IF NOT EXISTS (
        SELECT 1
        FROM pg_authid
        WHERE oid = runtime_role.oid
          AND rolpassword LIKE 'SCRAM-SHA-256$%'
          AND (
              rolvaliduntil IS NULL
              OR rolvaliduntil > clock_timestamp()
          )
    )
    THEN
        RAISE EXCEPTION 'V125: Invalid runtime password verifier';
    END IF;

    RAISE NOTICE
        'V101-V125: Database verified: %, tables=%, sequences=%',
        database_name,
        table_count,
        sequence_count;
END;
$verify$;

COMMIT;
SQL
        fail "V1 database security verification failed: $database"

    success "V1 database security verified: $database"
}

# ============================================================
# Runtime authentication
# ============================================================

verify_runtime_authentication() {
    database="$1"
    runtime_user="$2"
    runtime_password="$3"

    info "Verifying V1 runtime authentication: $database"

    result="$(
        PGPASSWORD="$runtime_password" \
        PGOPTIONS="-c default_transaction_read_only=on -c statement_timeout=10000 -c lock_timeout=5000 -c search_path=pg_catalog" \
        psql \
            --no-psqlrc \
            --no-password \
            --host=127.0.0.1 \
            --port=5432 \
            --username="$runtime_user" \
            --dbname="$database" \
            --set=ON_ERROR_STOP=1 \
            --tuples-only \
            --no-align \
            --quiet \
            --command="SELECT current_user || '|' || current_database() || '|' || current_setting('transaction_read_only')"
    )" || fail "V126: Runtime authentication failed: $database"

    unset runtime_password

    [ "$result" = "$runtime_user|$database|on" ] ||
        fail "V126: Unexpected runtime session identity"

    success "V126: Runtime authentication verified: $database"
}

# ============================================================
# Verification orchestration
# ============================================================

main() {
    validate_execution_mode "$@"

    trap cleanup EXIT
    trap 'exit 129' HUP
    trap 'exit 130' INT
    trap 'exit 143' TERM

    validate_environment

    verify_source_marker
    verify_migration_lock

    verify_global_security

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

    verify_source_marker
    verify_migration_lock

    success "All V1 database security assertions passed"
    success "V1 database security verification completed"
}

main "$@"
