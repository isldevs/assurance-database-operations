#!/bin/sh
set -eu
export LC_ALL=C
EXPECTED_TOTAL=93
PASSED=0
FAILED=0
GUARD_VERIFIED=0
IDENTITY_OWNER=wso2_identity_owner
SHARED_OWNER=wso2_shared_owner
AGENT_OWNER=wso2_agent_owner
sanitize_connection_environment() {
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
    unset PGSSLNEGOTIATION
    unset PGSSLCERTMODE
    unset PGSSLPASSWORD
    unset PGSSLKEYLOGFILE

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
    export PGAPPNAME=dbops-wso2-runtime-regression
    export PGOPTIONS="-c default_transaction_read_only=on -c statement_timeout=10000 -c lock_timeout=3000 -c search_path=pg_catalog"
}
sanitize_connection_environment

section() {
    printf '\n========== %s ==========\n' "$1"
}

fatal() {
    printf '[ERROR] %s\n' "$1" >&2
    exit 1
}

pass() {
    PASSED=$((PASSED + 1))
    printf '[PASS] %s\n' "$1"
}

fail() {
    FAILED=$((FAILED + 1))
    printf '[FAIL] %s\n' "$1" >&2
}

validate_identifier() {
    case "$1" in
        ""|*[!a-z0-9_]*|[!a-z]*)
            fatal "Invalid PostgreSQL identifier"
            ;;
    esac

    [ "${#1}" -le 63 ] ||
        fatal "PostgreSQL identifier exceeds maximum length"
}

validate_password() {
    case "$1" in
        ""|*[!0-9a-f]*)
            fatal "Invalid disposable credential format"
            ;;
    esac

    [ "${#1}" -eq 64 ] ||
        fatal "Disposable credentials must contain 64 hexadecimal characters"
}

validate_environment() {
    : "${PGDATA:?PGDATA is required}"
    : "${POSTGRES_USER:?Administrator username is required}"
    : "${POSTGRES_PASSWORD:?Administrator password is required}"

    : "${WSO2_IDENTITY_DB_NAME:?Identity database is required}"
    : "${WSO2_IDENTITY_DB_USERNAME:?Identity username is required}"
    : "${WSO2_IDENTITY_DB_PASSWORD:?Identity password is required}"

    : "${WSO2_SHARED_DB_NAME:?Shared database is required}"
    : "${WSO2_SHARED_DB_USERNAME:?Shared username is required}"
    : "${WSO2_SHARED_DB_PASSWORD:?Shared password is required}"

    : "${WSO2_AGENT_DB_NAME:?Agent database is required}"
    : "${WSO2_AGENT_DB_USERNAME:?Agent username is required}"
    : "${WSO2_AGENT_DB_PASSWORD:?Agent password is required}"

    for identifier in \
        "$POSTGRES_USER" \
        "$WSO2_IDENTITY_DB_NAME" \
        "$WSO2_IDENTITY_DB_USERNAME" \
        "$WSO2_SHARED_DB_NAME" \
        "$WSO2_SHARED_DB_USERNAME" \
        "$WSO2_AGENT_DB_NAME" \
        "$WSO2_AGENT_DB_USERNAME"
    do
        validate_identifier "$identifier"
    done

    for database in \
        "$WSO2_IDENTITY_DB_NAME" \
        "$WSO2_SHARED_DB_NAME" \
        "$WSO2_AGENT_DB_NAME"
    do
        case "$database" in
            postgres|template0|template1)
                fatal "Reserved database name"
                ;;
        esac
    done

    database_count="$(
        printf '%s\n' \
            "$WSO2_IDENTITY_DB_NAME" \
            "$WSO2_SHARED_DB_NAME" \
            "$WSO2_AGENT_DB_NAME" |
            sort -u |
            wc -l
    )"

    [ "$database_count" -eq 3 ] ||
        fatal "Database identifiers must be unique"

    for role in \
        "$POSTGRES_USER" \
        "$WSO2_IDENTITY_DB_USERNAME" \
        "$WSO2_SHARED_DB_USERNAME" \
        "$WSO2_AGENT_DB_USERNAME"
    do
        case "$role" in
            pg_*)
                fatal "Reserved PostgreSQL role name"
                ;;
        esac
    done

    role_count="$(
        printf '%s\n' \
            "$POSTGRES_USER" \
            "$WSO2_IDENTITY_DB_USERNAME" \
            "$WSO2_SHARED_DB_USERNAME" \
            "$WSO2_AGENT_DB_USERNAME" \
            "$IDENTITY_OWNER" \
            "$SHARED_OWNER" \
            "$AGENT_OWNER" |
            sort -u |
            wc -l
    )"

    [ "$role_count" -eq 7 ] ||
        fatal "Role identifiers must be unique"

    validate_password "$POSTGRES_PASSWORD"
    validate_password "$WSO2_IDENTITY_DB_PASSWORD"
    validate_password "$WSO2_SHARED_DB_PASSWORD"
    validate_password "$WSO2_AGENT_DB_PASSWORD"

    [ "$POSTGRES_PASSWORD" != "$WSO2_IDENTITY_DB_PASSWORD" ] &&
    [ "$POSTGRES_PASSWORD" != "$WSO2_SHARED_DB_PASSWORD" ] &&
    [ "$POSTGRES_PASSWORD" != "$WSO2_AGENT_DB_PASSWORD" ] &&
    [ "$WSO2_IDENTITY_DB_PASSWORD" != "$WSO2_SHARED_DB_PASSWORD" ] &&
    [ "$WSO2_IDENTITY_DB_PASSWORD" != "$WSO2_AGENT_DB_PASSWORD" ] &&
    [ "$WSO2_SHARED_DB_PASSWORD" != "$WSO2_AGENT_DB_PASSWORD" ] ||
        fatal "Disposable credentials must be unique"
}

verify_disposable_guard() {
    [ "$#" -eq 1 ] ||
        fatal "Exactly one execution argument is required"

    [ "$1" = "--disposable-only" ] ||
        fatal "Unsupported execution mode"

    : "${DBOPS_REGRESSION_RUN_ID:?Regression run ID is required}"
    : "${DBOPS_REGRESSION_CLUSTER_ID:?Disposable cluster ID is required}"

    case "$DBOPS_REGRESSION_RUN_ID" in
        ""|*[!0-9a-f]*)
            fatal "Invalid regression run ID"
            ;;
    esac

    [ "${#DBOPS_REGRESSION_RUN_ID}" -eq 32 ] ||
        fatal "Invalid regression run ID length"

    case "$DBOPS_REGRESSION_CLUSTER_ID" in
        ""|*[!0-9]*)
            fatal "Invalid disposable cluster identifier"
            ;;
    esac

    [ -d "$PGDATA" ] ||
        fatal "PostgreSQL data directory is unavailable"

    sentinel="$PGDATA/.dbops-regression-disposable"

    [ -f "$sentinel" ] &&
    [ ! -L "$sentinel" ] ||
        fatal "Disposable fixture sentinel is missing or unsafe"

    printf '%s\n' \
        "$DBOPS_REGRESSION_RUN_ID" \
        "$DBOPS_REGRESSION_CLUSTER_ID" |
        cmp -s - "$sentinel" ||
        fatal "Disposable fixture sentinel does not match authorization"

    marker="$PGDATA/.wso2-initialized"

    [ -f "$marker" ] &&
    [ ! -L "$marker" ] ||
        fatal "Fixture initialization marker is missing or unsafe"

    printf '%s\n' "WSO2_IS_7.3.0_SCHEMA_V2" |
        cmp -s - "$marker" ||
        fatal "Disposable fixture must have Schema V2"

    control_data="$(pg_controldata "$PGDATA")" ||
        fatal "Unable to inspect local cluster control data"

    local_cluster_id="$(
        printf '%s\n' "$control_data" |
            awk -F: '
                $1 == "Database system identifier" {
                    gsub(/[[:space:]]/, "", $2)
                    print $2
                }
            '
    )" || fatal "Unable to extract local cluster identity"

    case "$local_cluster_id" in
        ""|*[!0-9]*)
            fatal "Invalid local cluster identifier"
            ;;
    esac

    [ "$local_cluster_id" = "$DBOPS_REGRESSION_CLUSTER_ID" ] ||
        fatal "Local cluster is not the authorized disposable fixture"

    # The first SQL connection is permitted only after all
    # filesystem and local cluster checks have succeeded.

    server_cluster_id="$(
        PGPASSWORD="$POSTGRES_PASSWORD" \
            psql -X -w -Atq \
                -h 127.0.0.1 \
                -p 5432 \
                -U "$POSTGRES_USER" \
                -d postgres \
                -v ON_ERROR_STOP=1 \
                -c "SELECT system_identifier
                    FROM pg_catalog.pg_control_system()"
    )" || fatal "Unable to verify disposable server identity"

    [ "$server_cluster_id" = "$local_cluster_id" ] ||
        fatal "Connected server is not the authorized local cluster"

    server_data_directory="$(
        PGPASSWORD="$POSTGRES_PASSWORD" \
            psql -X -w -Atq \
                -h 127.0.0.1 \
                -p 5432 \
                -U "$POSTGRES_USER" \
                -d postgres \
                -v ON_ERROR_STOP=1 \
                -c "SHOW data_directory"
    )" || fatal "Unable to verify server data directory"

    local_path="$(realpath -e -- "$PGDATA")" ||
        fatal "Unable to resolve local data directory"

    server_path="$(realpath -e -- "$server_data_directory")" ||
        fatal "Unable to resolve server data directory"

    [ -n "$local_path" ] &&
    [ -n "$server_path" ] &&
    [ "$local_path" = "$server_path" ] ||
        fatal "Disposable server data directory mismatch"

    GUARD_VERIFIED=1
}

trap 'unset RUNTIME_PASSWORD PGPASSWORD' EXIT
trap 'exit 129' HUP
trap 'exit 130' INT
trap 'exit 143' TERM
admin_sql() {
    [ "$GUARD_VERIFIED" -eq 1 ] || fatal "SQL execution is not authorized"
    PGPASSWORD="$POSTGRES_PASSWORD" psql -X -w -Atq \
        -h 127.0.0.1 -p 5432 -U "$POSTGRES_USER" -d "$DATABASE" \
        -v ON_ERROR_STOP=1 -v runtime_user="${RUNTIME_USER:-}" \
        -v owner_user="${OWNER_USER:-}" -v other_database="${OTHER_DATABASE:-}" \
        -v other_database_two="${OTHER_DATABASE_TWO:-}" \
        -v identity_user="$WSO2_IDENTITY_DB_USERNAME" \
        -v shared_user="$WSO2_SHARED_DB_USERNAME" -v agent_user="$WSO2_AGENT_DB_USERNAME"
}
assert_sql() {
    if output=$( { printf '%s\n' 'BEGIN READ ONLY;'; cat; printf '%s\n' 'ROLLBACK;'; } | admin_sql 2>&1) && [ "$output" = "$2" ]; then
        pass "$1"
    else
        fail "$1: unexpected result or SQL failure"
    fi
}

verify_database() {
    label="$1"
    DATABASE="$2"
    RUNTIME_USER="$3"
    RUNTIME_PASSWORD="$4"
    OWNER_USER="$5"
    OTHER_DATABASE="$6"
    OTHER_DATABASE_TWO="$7"
    section "$label DATABASE PERMISSIONS"
    assert_sql "$label B01 Database ownership" "t" <<'SQL'
SELECT pg_get_userbyid(datdba) = :'owner_user'
FROM pg_database
WHERE datname = current_database();
SQL
    assert_sql "$label B02 Public schema ownership" "t" <<'SQL'
SELECT pg_get_userbyid(nspowner) = :'owner_user'
FROM pg_namespace
WHERE nspname = 'public';
SQL
    assert_sql "$label B03 Runtime role restrictions" "t" <<'SQL'
SELECT rolcanlogin
       AND NOT rolsuper
       AND NOT rolcreatedb
       AND NOT rolcreaterole
       AND NOT rolreplication
       AND NOT rolbypassrls
       AND NOT rolinherit
FROM pg_roles
WHERE rolname = :'runtime_user';
SQL
    assert_sql "$label B04 Owner role restrictions" "t" <<'SQL'
SELECT NOT rolcanlogin
       AND NOT rolsuper
       AND NOT rolcreatedb
       AND NOT rolcreaterole
       AND NOT rolreplication
       AND NOT rolbypassrls
FROM pg_roles
WHERE rolname = :'owner_user';
SQL

    assert_sql "$label B05 No unauthorized role memberships" "t" <<'SQL'
WITH protected_roles AS MATERIALIZED (
    SELECT oid
    FROM pg_roles
    WHERE rolname IN (
        :'runtime_user',
        :'owner_user'
    )
)
SELECT
    (SELECT count(*) FROM protected_roles) = 2
    AND NOT EXISTS (
        SELECT 1
        FROM pg_auth_members m
        WHERE m.member IN (
            SELECT oid
            FROM protected_roles
        )
        OR m.roleid IN (
            SELECT oid
            FROM protected_roles
        )
    );
SQL
    assert_sql "$label B06 Own database CONNECT allowed without delegation" "t" <<'SQL'
   SELECT
       has_database_privilege(
           :'runtime_user',
           current_database(),
           'CONNECT'
       )
       AND NOT has_database_privilege(
           :'runtime_user',
           current_database(),
           'CONNECT WITH GRANT OPTION'
       );
SQL
    assert_sql "$label B07 Cross-database CONNECT denied" "t" <<'SQL'
SELECT NOT has_database_privilege(
    :'runtime_user',
    :'other_database',
    'CONNECT'
);
SQL
    assert_sql "$label B08 Second foreign database CONNECT denied" "t" <<'SQL'
SELECT NOT has_database_privilege(
    :'runtime_user',
    :'other_database_two',
    'CONNECT'
);
SQL
    assert_sql "$label B09 Administrative database CONNECT denied" "t" <<'SQL'
SELECT NOT has_database_privilege(
    :'runtime_user',
    'postgres',
    'CONNECT'
);
SQL
    assert_sql "$label B10 Template database CONNECT denied" "t" <<'SQL'
SELECT NOT has_database_privilege(
           :'runtime_user',
           'template0',
           'CONNECT'
       )
       AND NOT has_database_privilege(
           :'runtime_user',
           'template1',
           'CONNECT'
       );
SQL
    assert_sql "$label B11 Database CREATE denied" "t" <<'SQL'
SELECT NOT has_database_privilege(
    :'runtime_user',
    current_database(),
    'CREATE'
);
SQL
    assert_sql "$label B12 Temporary table creation denied" "t" <<'SQL'
SELECT NOT has_database_privilege(
    :'runtime_user',
    current_database(),
    'TEMPORARY'
);
SQL
    assert_sql "$label B13 Public schema USAGE allowed without delegation" "t" <<'SQL'
    SELECT
        has_schema_privilege(
            :'runtime_user',
            'public',
            'USAGE'
        )
        AND NOT has_schema_privilege(
            :'runtime_user',
            'public',
            'USAGE WITH GRANT OPTION'
        );
SQL
    assert_sql "$label B14 Public schema CREATE denied" "t" <<'SQL'
SELECT NOT has_schema_privilege(
    :'runtime_user',
    'public',
    'CREATE'
);
SQL
    assert_sql "$label B15 Vendor tables exist" "t" <<'SQL'
SELECT EXISTS (
    SELECT 1
    FROM pg_class c
    JOIN pg_namespace n ON n.oid = c.relnamespace
    WHERE n.nspname = 'public'
      AND c.relkind IN ('r', 'p')
);
SQL
    assert_sql "$label B16 All vendor tables have correct ownership" "t" <<'SQL'
SELECT COALESCE(
    bool_and(pg_get_userbyid(c.relowner) = :'owner_user'),
    false
)
FROM pg_class c
JOIN pg_namespace n ON n.oid = c.relnamespace
WHERE n.nspname = 'public'
  AND c.relkind IN ('r', 'p');
SQL
    assert_sql "$label B17 Required table DML allowed without delegation" "t" <<'SQL'
    WITH vendor_tables AS MATERIALIZED (
        SELECT c.oid
        FROM pg_class c
        JOIN pg_namespace n ON n.oid = c.relnamespace
        WHERE n.nspname = 'public'
          AND c.relkind IN ('r', 'p')
    )
    SELECT COALESCE(
        bool_and(
            has_table_privilege(
                :'runtime_user', oid, 'SELECT'
            )
            AND has_table_privilege(
                :'runtime_user', oid, 'INSERT'
            )
            AND has_table_privilege(
                :'runtime_user', oid, 'UPDATE'
            )
            AND has_table_privilege(
                :'runtime_user', oid, 'DELETE'
            )
            AND NOT has_table_privilege(
                :'runtime_user', oid, 'SELECT WITH GRANT OPTION'
            )
            AND NOT has_table_privilege(
                :'runtime_user', oid, 'INSERT WITH GRANT OPTION'
            )
            AND NOT has_table_privilege(
                :'runtime_user', oid, 'UPDATE WITH GRANT OPTION'
            )
            AND NOT has_table_privilege(
                :'runtime_user', oid, 'DELETE WITH GRANT OPTION'
            )
            AND NOT has_any_column_privilege(
                :'runtime_user', oid, 'SELECT WITH GRANT OPTION'
            )
            AND NOT has_any_column_privilege(
                :'runtime_user', oid, 'INSERT WITH GRANT OPTION'
            )
            AND NOT has_any_column_privilege(
                :'runtime_user', oid, 'UPDATE WITH GRANT OPTION'
            )
        ),
        false
    )
    FROM vendor_tables;
SQL
    assert_sql "$label B18 All prohibited table and column privileges denied" "t" <<'SQL'
    WITH vendor_tables AS MATERIALIZED (
        SELECT c.oid
        FROM pg_class c
        JOIN pg_namespace n ON n.oid = c.relnamespace
        WHERE n.nspname = 'public'
          AND c.relkind IN ('r', 'p')
    )
    SELECT COALESCE(
        bool_and(
            NOT has_table_privilege(
                :'runtime_user', oid, 'TRUNCATE'
            )
            AND NOT has_table_privilege(
                :'runtime_user', oid, 'TRIGGER'
            )
            AND NOT has_table_privilege(
                :'runtime_user', oid, 'REFERENCES'
            )
            AND NOT has_table_privilege(
                :'runtime_user', oid, 'MAINTAIN'
            )
            AND NOT has_any_column_privilege(
                :'runtime_user', oid, 'REFERENCES'
            )
        ),
        false
    )
    FROM vendor_tables;
SQL
    assert_sql "$label B19 Exact vendor sequence inventory" "t" <<'SQL'
WITH inventory(owner_name, sequence_name) AS (
    VALUES
        ('wso2_identity_owner', 'api_resource_cursor_key_seq'),
        ('wso2_identity_owner', 'api_resource_property_seq'),
        ('wso2_identity_owner', 'api_resource_seq'),
        ('wso2_identity_owner', 'app_group_association_seq'),
        ('wso2_identity_owner', 'authorization_details_types_cursor_key_seq'),
        ('wso2_identity_owner', 'authorization_details_types_seq'),
        ('wso2_identity_owner', 'authorized_api_seq'),
        ('wso2_identity_owner', 'authorized_scope_seq'),
        ('wso2_identity_owner', 'idn_associated_id_seq'),
        ('wso2_identity_owner', 'idn_async_operation_status_seq'),
        ('wso2_identity_owner', 'idn_async_operation_status_unit_seq'),
        ('wso2_identity_owner', 'idn_auth_user_session_mapping_pk_seq'),
        ('wso2_identity_owner', 'idn_auth_wait_status_seq'),
        ('wso2_identity_owner', 'idn_certificate_pk_seq'),
        ('wso2_identity_owner', 'idn_claim_dialect_seq'),
        ('wso2_identity_owner', 'idn_claim_mapped_attribute_seq'),
        ('wso2_identity_owner', 'idn_claim_mapping_seq'),
        ('wso2_identity_owner', 'idn_claim_property_seq'),
        ('wso2_identity_owner', 'idn_claim_seq'),
        ('wso2_identity_owner', 'idn_cors_origin_pk_seq'),
        ('wso2_identity_owner', 'idn_custom_content_app_seq'),
        ('wso2_identity_owner', 'idn_custom_content_org_seq'),
        ('wso2_identity_owner', 'idn_fed_auth_session_mapping_id_seq'),
        ('wso2_identity_owner', 'idn_flow_node_executor_id_seq'),
        ('wso2_identity_owner', 'idn_flow_node_executor_meta_id_seq'),
        ('wso2_identity_owner', 'idn_flow_node_id_seq'),
        ('wso2_identity_owner', 'idn_flow_node_mapping_id_seq'),
        ('wso2_identity_owner', 'idn_flow_page_id_seq'),
        ('wso2_identity_owner', 'idn_flow_page_meta_id_seq'),
        ('wso2_identity_owner', 'idn_notification_app_template_seq'),
        ('wso2_identity_owner', 'idn_notification_org_template_seq'),
        ('wso2_identity_owner', 'idn_notification_type_seq'),
        ('wso2_identity_owner', 'idn_oauth2_access_token_attributes_pk_seq'),
        ('wso2_identity_owner', 'idn_oauth2_access_token_audit_pk_seq'),
        ('wso2_identity_owner', 'idn_oauth2_access_token_authorization_details_seq'),
        ('wso2_identity_owner', 'idn_oauth2_authz_code_actor_seq'),
        ('wso2_identity_owner', 'idn_oauth2_authz_code_authorization_details_seq'),
        ('wso2_identity_owner', 'idn_oauth2_ciba_request_scopes_pk_seq'),
        ('wso2_identity_owner', 'idn_oauth2_device_flow_scopes_id_seq'),
        ('wso2_identity_owner', 'idn_oauth2_scope_binding_pk_seq'),
        ('wso2_identity_owner', 'idn_oauth2_scope_pk_seq'),
        ('wso2_identity_owner', 'idn_oauth2_token_binding_pk_seq'),
        ('wso2_identity_owner', 'idn_oauth2_token_claims_seq'),
        ('wso2_identity_owner', 'idn_oauth2_user_consent_pk_seq'),
        ('wso2_identity_owner', 'idn_oauth2_user_consented_authorization_details_seq'),
        ('wso2_identity_owner', 'idn_oauth2_user_consented_scopes_pk_seq'),
        ('wso2_identity_owner', 'idn_oauth_consumer_apps_pk_seq'),
        ('wso2_identity_owner', 'idn_oidc_property_seq'),
        ('wso2_identity_owner', 'idn_oidc_req_object_claim_values_seq'),
        ('wso2_identity_owner', 'idn_oidc_req_object_claims_seq'),
        ('wso2_identity_owner', 'idn_oidc_request_object_ref_seq'),
        ('wso2_identity_owner', 'idn_oidc_scope_claim_mapping_pk_seq'),
        ('wso2_identity_owner', 'idn_org_user_invitation_seq'),
        ('wso2_identity_owner', 'idn_org_user_invite_assignment_seq'),
        ('wso2_identity_owner', 'idn_password_history_data_pk_seq'),
        ('wso2_identity_owner', 'idn_rule_references_seq'),
        ('wso2_identity_owner', 'idn_rule_seq'),
        ('wso2_identity_owner', 'idn_saml2_artifact_store_seq'),
        ('wso2_identity_owner', 'idn_saml2_assertion_store_seq'),
        ('wso2_identity_owner', 'idn_saml2_sp_property_seq'),
        ('wso2_identity_owner', 'idn_saml2_sp_seq'),
        ('wso2_identity_owner', 'idn_scim_group_pk_seq'),
        ('wso2_identity_owner', 'idn_sts_store_pk_seq'),
        ('wso2_identity_owner', 'idn_vc_claims_seq'),
        ('wso2_identity_owner', 'idn_vc_template_cursor_key_seq'),
        ('wso2_identity_owner', 'idn_webhook_channels_seq'),
        ('wso2_identity_owner', 'idn_webhook_seq'),
        ('wso2_identity_owner', 'idn_webhook_topic_seq'),
        ('wso2_identity_owner', 'idp_authenticator_prop_seq'),
        ('wso2_identity_owner', 'idp_authenticator_seq'),
        ('wso2_identity_owner', 'idp_claim_mapping_seq'),
        ('wso2_identity_owner', 'idp_claim_seq'),
        ('wso2_identity_owner', 'idp_group_seq'),
        ('wso2_identity_owner', 'idp_local_claim_seq'),
        ('wso2_identity_owner', 'idp_metadata_seq'),
        ('wso2_identity_owner', 'idp_prov_config_prop_seq'),
        ('wso2_identity_owner', 'idp_prov_config_seq'),
        ('wso2_identity_owner', 'idp_prov_entity_seq'),
        ('wso2_identity_owner', 'idp_role_mapping_seq'),
        ('wso2_identity_owner', 'idp_role_seq'),
        ('wso2_identity_owner', 'idp_seq'),
        ('wso2_identity_owner', 'idv_claim_seq'),
        ('wso2_identity_owner', 'idvp_claim_mapping_seq'),
        ('wso2_identity_owner', 'idvp_config_seq'),
        ('wso2_identity_owner', 'idvp_seq'),
        ('wso2_identity_owner', 'scope_cursor_key_seq'),
        ('wso2_identity_owner', 'scope_seq'),
        ('wso2_identity_owner', 'sp_app_seq'),
        ('wso2_identity_owner', 'sp_auth_script_seq'),
        ('wso2_identity_owner', 'sp_auth_step_seq'),
        ('wso2_identity_owner', 'sp_claim_dialect_seq'),
        ('wso2_identity_owner', 'sp_claim_mapping_seq'),
        ('wso2_identity_owner', 'sp_inbound_auth_seq'),
        ('wso2_identity_owner', 'sp_metadata_seq'),
        ('wso2_identity_owner', 'sp_prov_connector_seq'),
        ('wso2_identity_owner', 'sp_req_path_auth_seq'),
        ('wso2_identity_owner', 'sp_role_mapping_seq'),
        ('wso2_identity_owner', 'sp_shared_app_pk_seq'),
        ('wso2_identity_owner', 'sp_template_seq'),
        ('wso2_identity_owner', 'sp_trusted_apps_seq'),
        ('wso2_identity_owner', 'wf_workflow_association_pk_seq'),
        ('wso2_identity_owner', 'cm_consent_receipt_property_pk_seq'),
        ('wso2_identity_owner', 'cm_pii_category_pk_seq'),
        ('wso2_identity_owner', 'cm_purpose_category_pk_seq'),
        ('wso2_identity_owner', 'cm_purpose_pii_cat_assoc_pk_seq'),
        ('wso2_identity_owner', 'cm_purpose_pk_seq'),
        ('wso2_identity_owner', 'cm_receipt_sp_assoc_pk_seq'),
        ('wso2_identity_owner', 'cm_sp_purpose_assoc_pk_seq'),
        ('wso2_identity_owner', 'cm_sp_purpose_pii_cat_assoc_pk_seq'),
        ('wso2_identity_owner', 'cm_sp_purpose_purpose_cat_assc_pk_seq'),
        ('wso2_shared_owner', 'key_store_pk_seq'),
        ('wso2_shared_owner', 'reg_association_pk_seq'),
        ('wso2_shared_owner', 'reg_comment_pk_seq'),
        ('wso2_shared_owner', 'reg_content_pk_seq'),
        ('wso2_shared_owner', 'reg_log_pk_seq'),
        ('wso2_shared_owner', 'reg_path_pk_seq'),
        ('wso2_shared_owner', 'reg_property_pk_seq'),
        ('wso2_shared_owner', 'reg_rating_pk_seq'),
        ('wso2_shared_owner', 'reg_resource_comment_pk_seq'),
        ('wso2_shared_owner', 'reg_resource_pk_seq'),
        ('wso2_shared_owner', 'reg_resource_property_pk_seq'),
        ('wso2_shared_owner', 'reg_resource_rating_pk_seq'),
        ('wso2_shared_owner', 'reg_resource_tag_pk_seq'),
        ('wso2_shared_owner', 'reg_snapshot_pk_seq'),
        ('wso2_shared_owner', 'reg_tag_pk_seq'),
        ('wso2_shared_owner', 'um_account_mapping_seq'),
        ('wso2_shared_owner', 'um_claim_behavior_pk_seq'),
        ('wso2_shared_owner', 'um_claim_pk_seq'),
        ('wso2_shared_owner', 'um_dialect_pk_seq'),
        ('wso2_shared_owner', 'um_domain_pk_seq'),
        ('wso2_shared_owner', 'um_group_uuid_domain_mapper_pk_seq'),
        ('wso2_shared_owner', 'um_hybrid_group_role_pk_seq'),
        ('wso2_shared_owner', 'um_hybrid_remember_me_pk_seq'),
        ('wso2_shared_owner', 'um_hybrid_role_audience_pk_seq'),
        ('wso2_shared_owner', 'um_hybrid_role_pk_seq'),
        ('wso2_shared_owner', 'um_hybrid_user_role_pk_seq'),
        ('wso2_shared_owner', 'um_hybrid_user_role_restricted_edit_permissions_pk_seq'),
        ('wso2_shared_owner', 'um_module_pk_seq'),
        ('wso2_shared_owner', 'um_org_attribute_pk_seq'),
        ('wso2_shared_owner', 'um_org_discovery_pk_seq'),
        ('wso2_shared_owner', 'um_org_permission_pk_seq'),
        ('wso2_shared_owner', 'um_org_user_association_pk_seq'),
        ('wso2_shared_owner', 'um_permission_pk_seq'),
        ('wso2_shared_owner', 'um_profile_config_pk_seq'),
        ('wso2_shared_owner', 'um_resource_sharing_policy_pk_seq'),
        ('wso2_shared_owner', 'um_role_permission_pk_seq'),
        ('wso2_shared_owner', 'um_role_pk_seq'),
        ('wso2_shared_owner', 'um_shared_resource_attributes_pk_seq'),
        ('wso2_shared_owner', 'um_shared_role_pk_seq'),
        ('wso2_shared_owner', 'um_shared_user_role_pk_seq'),
        ('wso2_shared_owner', 'um_system_role_pk_seq'),
        ('wso2_shared_owner', 'um_system_user_pk_seq'),
        ('wso2_shared_owner', 'um_system_user_role_pk_seq'),
        ('wso2_shared_owner', 'um_tenant_pk_seq'),
        ('wso2_shared_owner', 'um_user_attribute_pk_seq'),
        ('wso2_shared_owner', 'um_user_permission_pk_seq'),
        ('wso2_shared_owner', 'um_user_pk_seq'),
        ('wso2_shared_owner', 'um_user_role_pk_seq'),
        ('wso2_shared_owner', 'um_uuid_domain_mapper_pk_seq'),
        ('wso2_agent_owner', 'um_role_pk_seq'),
        ('wso2_agent_owner', 'um_user_attribute_pk_seq'),
        ('wso2_agent_owner', 'um_user_pk_seq'),
        ('wso2_agent_owner', 'um_user_role_pk_seq')
),
expected(sequence_name) AS (
    SELECT sequence_name COLLATE "C"
    FROM inventory
    WHERE owner_name = :'owner_user'
),
actual(sequence_name) AS (
    SELECT c.relname::text COLLATE "C"
    FROM pg_class c
    JOIN pg_namespace n ON n.oid = c.relnamespace
    WHERE n.nspname = 'public'
      AND c.relkind = 'S'
)
SELECT
    EXISTS (SELECT 1 FROM expected)
    AND NOT EXISTS (
        SELECT sequence_name FROM expected
        EXCEPT ALL
        SELECT sequence_name FROM actual
    )
    AND NOT EXISTS (
        SELECT sequence_name FROM actual
        EXCEPT ALL
        SELECT sequence_name FROM expected
    );
SQL
    assert_sql "$label B20 All existing sequences have correct ownership" "t" <<'SQL'
SELECT NOT EXISTS (
    SELECT 1
    FROM pg_sequence s
    JOIN pg_class c ON c.oid = s.seqrelid
    JOIN pg_namespace n ON n.oid = c.relnamespace
    WHERE n.nspname = 'public'
      AND pg_get_userbyid(c.relowner) <> :'owner_user'
);
SQL
    assert_sql "$label B21 Required sequence privileges allowed without delegation" "t" <<'SQL'
    WITH vendor_sequences AS MATERIALIZED (
        SELECT s.seqrelid AS oid
        FROM pg_sequence s
        JOIN pg_class c ON c.oid = s.seqrelid
        JOIN pg_namespace n ON n.oid = c.relnamespace
        WHERE n.nspname = 'public'
    )
    SELECT NOT EXISTS (
        SELECT 1
        FROM vendor_sequences
        WHERE NOT has_sequence_privilege(
                  :'runtime_user', oid, 'USAGE'
              )
           OR NOT has_sequence_privilege(
                  :'runtime_user', oid, 'SELECT'
              )
           OR has_sequence_privilege(
                  :'runtime_user', oid, 'USAGE WITH GRANT OPTION'
              )
           OR has_sequence_privilege(
                  :'runtime_user', oid, 'SELECT WITH GRANT OPTION'
              )
    );
SQL
    assert_sql "$label B22 Sequence UPDATE privilege denied" "t" <<'SQL'
WITH vendor_sequences AS MATERIALIZED (
    SELECT s.seqrelid AS oid
    FROM pg_sequence s
    JOIN pg_class c ON c.oid = s.seqrelid
    JOIN pg_namespace n ON n.oid = c.relnamespace
    WHERE n.nspname = 'public'
)
SELECT NOT EXISTS (
    SELECT 1
    FROM vendor_sequences
    WHERE has_sequence_privilege(
        :'runtime_user', oid, 'UPDATE'
    )
);
SQL
    assert_sql "$label B23 Routine EXECUTE denied" "t" <<'SQL'
WITH routines AS MATERIALIZED (SELECT p.oid FROM pg_proc p JOIN pg_namespace n ON n.oid=p.pronamespace WHERE n.nspname='public') SELECT NOT EXISTS (SELECT 1 FROM routines WHERE has_function_privilege(:'runtime_user',oid,'EXECUTE'));
SQL

    if verify_default_acl r; then
        pass "$label B24 Exact effective default table ACL"
    else
        fail "$label B24 Effective default table ACL mismatch"
    fi

    if verify_default_acl S; then
        pass "$label B25 Exact effective default sequence ACL"
    else
        fail "$label B25 Effective default sequence ACL mismatch"
    fi

    if verify_default_acl f; then
        pass "$label B26 Exact effective default routine ACL"
    else
        fail "$label B26 Effective default routine ACL mismatch"
    fi

    [ "$GUARD_VERIFIED" -eq 1 ] || fatal "SQL execution is not authorized"
    if output=$(PGPASSWORD="$RUNTIME_PASSWORD" psql -X -w -Atq -h 127.0.0.1 -p 5432 -U "$RUNTIME_USER" -d "$DATABASE" -v ON_ERROR_STOP=1 -c "BEGIN READ ONLY; SELECT current_user; ROLLBACK;" 2>&1) && [ "$output" = "$RUNTIME_USER" ]; then
        pass "$label B27 Runtime authentication"
    else
        fail "$label B27 Runtime authentication"
    fi
    unset RUNTIME_PASSWORD
}


verify_default_acl() (
    [ "$GUARD_VERIFIED" -eq 1 ] ||
        fatal "SQL execution is not authorized"

    [ "$#" -eq 1 ] ||
        fatal "Invalid default ACL verification arguments"

    object_type="$1"

    case "$object_type" in
        r)
            builtin_type=r
            ;;

        S)
            builtin_type=s
            ;;

        f)
            builtin_type=f
            ;;

        *)
            fatal "Unsupported default ACL object type"
            ;;
    esac

    if acl_output="$(
        {
            printf '%s\n' 'BEGIN READ ONLY;'
            cat <<'SQL'
WITH roles AS MATERIALIZED (
    SELECT
        (
            SELECT oid
            FROM pg_roles
            WHERE rolname = :'owner_user'
        ) AS owner_id,
        (
            SELECT oid
            FROM pg_roles
            WHERE rolname = :'runtime_user'
        ) AS runtime_id
),
effective_acl AS MATERIALIZED (
    SELECT
        a.grantor,
        a.grantee,
        a.privilege_type,
        a.is_grantable
    FROM roles r
    CROSS JOIN LATERAL aclexplode(
        COALESCE(
            (
                SELECT d.defaclacl
                FROM pg_default_acl d
                WHERE d.defaclrole = r.owner_id
                  AND d.defaclnamespace = 0
                  AND d.defaclobjtype = :'object_type'
            ),
            acldefault(
                :'builtin_type'::"char",
                r.owner_id
            )
        )
    ) a

    UNION ALL

    SELECT
        a.grantor,
        a.grantee,
        a.privilege_type,
        a.is_grantable
    FROM roles r
    JOIN pg_default_acl d
        ON d.defaclrole = r.owner_id
    JOIN pg_namespace n
        ON n.oid = d.defaclnamespace
    CROSS JOIN LATERAL aclexplode(d.defaclacl) a
    WHERE n.nspname = 'public'
      AND d.defaclobjtype = :'object_type'
),
expected_owner AS (
    SELECT a.privilege_type
    FROM roles r
    CROSS JOIN LATERAL aclexplode(
        acldefault(
            :'builtin_type'::"char",
            r.owner_id
        )
    ) a
    WHERE a.grantee = r.owner_id
),
expected_runtime AS (
    SELECT v.privilege_type
    FROM (
        VALUES
            ('r', 'SELECT'),
            ('r', 'INSERT'),
            ('r', 'UPDATE'),
            ('r', 'DELETE'),
            ('S', 'USAGE'),
            ('S', 'SELECT')
    ) v(object_type, privilege_type)
    WHERE v.object_type = :'object_type'
),
expected_acl AS (
    SELECT
        r.owner_id AS grantee,
        e.privilege_type
    FROM roles r
    CROSS JOIN expected_owner e

    UNION

    SELECT
        r.runtime_id AS grantee,
        e.privilege_type
    FROM roles r
    CROSS JOIN expected_runtime e
),
actual_acl AS (
    SELECT DISTINCT
        grantee,
        privilege_type
    FROM effective_acl
)
SELECT
    r.owner_id IS NOT NULL
    AND r.runtime_id IS NOT NULL
    AND r.owner_id <> r.runtime_id

    AND NOT EXISTS (
        SELECT 1
        FROM effective_acl a
        WHERE a.grantor IS DISTINCT FROM r.owner_id
    )

    AND NOT EXISTS (
        SELECT 1
        FROM effective_acl a
        WHERE a.grantee <> r.owner_id
          AND a.is_grantable
    )

    AND NOT EXISTS (
        SELECT grantee, privilege_type
        FROM expected_acl

        EXCEPT

        SELECT grantee, privilege_type
        FROM actual_acl
    )

    AND NOT EXISTS (
        SELECT grantee, privilege_type
        FROM actual_acl

        EXCEPT

        SELECT grantee, privilege_type
        FROM expected_acl
    )
FROM roles r;
SQL
            printf '%s\n' 'ROLLBACK;'
        } |
            PGPASSWORD="$POSTGRES_PASSWORD" \
                psql -X -w -Atq \
                    -h 127.0.0.1 \
                    -p 5432 \
                    -U "$POSTGRES_USER" \
                    -d "$DATABASE" \
                    -v ON_ERROR_STOP=1 \
                    -v owner_user="$OWNER_USER" \
                    -v runtime_user="$RUNTIME_USER" \
                    -v object_type="$object_type" \
                    -v builtin_type="$builtin_type" \
                    2>&1
    )" && [ "$acl_output" = "t" ]; then
        exit 0
    fi

    exit 1
)

verify_agent() {
    DATABASE="$WSO2_AGENT_DB_NAME"
    assert_sql "B28 Exact AgentIdentity table inventory" "t" <<'SQL'
    WITH expected(table_name, relation_kind) AS (
        VALUES
            ('um_role', 'r'),
            ('um_user', 'r'),
            ('um_user_attribute', 'r'),
            ('um_user_role', 'r')
    ),
    actual(table_name, relation_kind) AS (
        SELECT
            c.relname::text,
            c.relkind::text
        FROM pg_class c
        JOIN pg_namespace n ON n.oid = c.relnamespace
        WHERE n.nspname = 'public'
          AND c.relkind IN ('r', 'p', 'f')
    )
    SELECT NOT EXISTS (
        (
            SELECT table_name, relation_kind
            FROM expected

            EXCEPT ALL

            SELECT table_name, relation_kind
            FROM actual
        )
        UNION ALL
        (
            SELECT table_name, relation_kind
            FROM actual

            EXCEPT ALL

            SELECT table_name, relation_kind
            FROM expected
        )
    );
SQL
    assert_sql "B29 Exact AgentIdentity sequence inventory" "t" <<'SQL'
WITH expected(sequence_name) AS (
    SELECT sequence_name COLLATE "C"
    FROM (VALUES
        ('um_role_pk_seq'),
        ('um_user_attribute_pk_seq'),
        ('um_user_pk_seq'),
        ('um_user_role_pk_seq')
    ) AS inventory(sequence_name)
),
actual(sequence_name) AS (
    SELECT c.relname::text COLLATE "C"
    FROM pg_class c
    JOIN pg_namespace n ON n.oid = c.relnamespace
    WHERE n.nspname = 'public'
      AND c.relkind = 'S'
)
SELECT
    EXISTS (SELECT 1 FROM expected)
    AND NOT EXISTS (
        SELECT sequence_name FROM expected
        EXCEPT ALL
        SELECT sequence_name FROM actual
    )
    AND NOT EXISTS (
        SELECT sequence_name FROM actual
        EXCEPT ALL
        SELECT sequence_name FROM expected
    );
SQL
    assert_sql "B30 Exact constraint definitions" "t" <<'SQL'
WITH expected(def) AS (VALUES ('um_role:PRIMARY KEY (um_id, um_tenant_id)'),('um_user:PRIMARY KEY (um_id, um_tenant_id)'),('um_user_attribute:PRIMARY KEY (um_id, um_tenant_id)'),('um_user_role:PRIMARY KEY (um_id, um_tenant_id)')), actual(def) AS (SELECT t.relname || ':' || pg_get_constraintdef(c.oid)
    FROM pg_constraint c
    JOIN pg_class t ON t.oid=c.conrelid
    JOIN pg_namespace n ON n.oid=t.relnamespace
    WHERE n.nspname='public'
    AND c.contype='p'
    AND c.convalidated
    AND NOT c.condeferrable
    AND NOT c.condeferred)
    SELECT NOT EXISTS ((SELECT *
    FROM expected
    EXCEPT ALL SELECT *
    FROM actual)
    UNION ALL (SELECT *
    FROM actual
    EXCEPT ALL SELECT *
    FROM expected))
    AND (SELECT count(*)
    FROM pg_constraint c
    JOIN pg_class t ON t.oid=c.conrelid
    JOIN pg_namespace n ON n.oid=t.relnamespace
    WHERE n.nspname='public'
    AND c.contype='p')=4
AND NOT EXISTS (
    SELECT 1 FROM pg_constraint c
    JOIN pg_class t ON t.oid = c.conrelid
    JOIN pg_namespace n ON n.oid = t.relnamespace
    LEFT JOIN pg_index i ON i.indexrelid = c.conindid
    LEFT JOIN pg_class ix ON ix.oid = i.indexrelid
    LEFT JOIN pg_am am ON am.oid = ix.relam
    WHERE n.nspname = 'public' AND c.contype = 'p'
      AND (i.indexrelid IS NULL OR i.indrelid <> c.conrelid
        OR NOT i.indisvalid OR NOT i.indisready OR NOT i.indislive
        OR NOT i.indisunique OR NOT i.indimmediate
        OR i.indisprimary <> (c.contype = 'p')
        OR i.indpred IS NOT NULL OR i.indexprs IS NOT NULL
        OR i.indnatts <> i.indnkeyatts OR i.indnullsnotdistinct
        OR i.indkey::text <> array_to_string(c.conkey, ' ')
        OR am.amname IS DISTINCT FROM 'btree')
);
SQL
    assert_sql "B31 Exact constraint definitions" "t" <<'SQL'
WITH expected(def) AS (VALUES ('um_user_attribute:FOREIGN KEY (um_user_id, um_tenant_id) REFERENCES public.um_user(um_id, um_tenant_id)'),('um_user_role:FOREIGN KEY (um_role_id, um_tenant_id) REFERENCES public.um_role(um_id, um_tenant_id)'),('um_user_role:FOREIGN KEY (um_user_id, um_tenant_id) REFERENCES public.um_user(um_id, um_tenant_id)')), actual(def) AS (SELECT t.relname || ':' || pg_get_constraintdef(c.oid)
    FROM pg_constraint c
    JOIN pg_class t ON t.oid=c.conrelid
    JOIN pg_namespace n ON n.oid=t.relnamespace
    WHERE n.nspname='public'
    AND c.contype='f'
    AND c.convalidated
    AND NOT c.condeferrable
    AND NOT c.condeferred)
    SELECT NOT EXISTS ((SELECT *
    FROM expected
    EXCEPT ALL SELECT *
    FROM actual)
    UNION ALL (SELECT *
    FROM actual
    EXCEPT ALL SELECT *
    FROM expected))
    AND (SELECT count(*)
    FROM pg_constraint c
    JOIN pg_class t ON t.oid=c.conrelid
    JOIN pg_namespace n ON n.oid=t.relnamespace
    WHERE n.nspname='public'
    AND c.contype='f')=3
AND NOT EXISTS (
    SELECT 1 FROM pg_constraint c
    JOIN pg_class t ON t.oid = c.conrelid
    JOIN pg_namespace n ON n.oid = t.relnamespace
    WHERE n.nspname = 'public' AND c.contype = 'f'
      AND (
        (SELECT count(*) FROM pg_trigger g WHERE g.tgconstraint = c.oid) <> 4
        OR (SELECT count(*) FROM pg_trigger g
            JOIN pg_proc f ON f.oid = g.tgfoid
            JOIN pg_namespace fn ON fn.oid = f.pronamespace
            WHERE g.tgconstraint = c.oid AND g.tgisinternal
              AND g.tgenabled IN ('O', 'A') AND NOT g.tgdeferrable
              AND NOT g.tginitdeferred AND fn.nspname = 'pg_catalog'
              AND ((g.tgrelid = c.conrelid AND g.tgconstrrelid = c.confrelid
                    AND f.proname IN ('RI_FKey_check_ins', 'RI_FKey_check_upd'))
                OR (g.tgrelid = c.confrelid AND g.tgconstrrelid = c.conrelid
                    AND f.proname IN ('RI_FKey_noaction_del', 'RI_FKey_noaction_upd')))
           ) <> 4
        OR (SELECT count(DISTINCT g.tgfoid) FROM pg_trigger g
            WHERE g.tgconstraint = c.oid) <> 4
        OR NOT EXISTS (SELECT 1 FROM pg_index i
            WHERE i.indexrelid = c.conindid AND i.indrelid = c.confrelid
              AND i.indisvalid AND i.indisready AND i.indislive AND i.indisunique)
      )
);
SQL
    assert_sql "B32 Exact constraint definitions" "t" <<'SQL'
WITH expected(def) AS (VALUES ('um_role:UNIQUE (um_role_uuid)'),('um_role:UNIQUE (um_role_name, um_tenant_id)'),('um_user:UNIQUE (um_user_id)'),('um_user_role:UNIQUE (um_user_id, um_role_id, um_tenant_id)')), actual(def) AS (SELECT t.relname || ':' || pg_get_constraintdef(c.oid)
    FROM pg_constraint c
    JOIN pg_class t ON t.oid=c.conrelid
    JOIN pg_namespace n ON n.oid=t.relnamespace
    WHERE n.nspname='public'
    AND c.contype='u'
    AND c.convalidated
    AND NOT c.condeferrable
    AND NOT c.condeferred)
    SELECT NOT EXISTS ((SELECT *
    FROM expected
    EXCEPT ALL SELECT *
    FROM actual)
    UNION ALL (SELECT *
    FROM actual
    EXCEPT ALL SELECT *
    FROM expected))
    AND (SELECT count(*)
    FROM pg_constraint c
    JOIN pg_class t ON t.oid=c.conrelid
    JOIN pg_namespace n ON n.oid=t.relnamespace
    WHERE n.nspname='public'
    AND c.contype='u')=4
AND NOT EXISTS (
    SELECT 1 FROM pg_constraint c
    JOIN pg_class t ON t.oid = c.conrelid
    JOIN pg_namespace n ON n.oid = t.relnamespace
    LEFT JOIN pg_index i ON i.indexrelid = c.conindid
    LEFT JOIN pg_class ix ON ix.oid = i.indexrelid
    LEFT JOIN pg_am am ON am.oid = ix.relam
    WHERE n.nspname = 'public' AND c.contype = 'u'
      AND (i.indexrelid IS NULL OR i.indrelid <> c.conrelid
        OR NOT i.indisvalid OR NOT i.indisready OR NOT i.indislive
        OR NOT i.indisunique OR NOT i.indimmediate
        OR i.indisprimary <> (c.contype = 'p')
        OR i.indpred IS NOT NULL OR i.indexprs IS NOT NULL
        OR i.indnatts <> i.indnkeyatts OR i.indnullsnotdistinct
        OR i.indkey::text <> array_to_string(c.conkey, ' ')
        OR am.amname IS DISTINCT FROM 'btree')
);
SQL
    assert_sql "B33 Exact explicit indexes" "t" <<'SQL'
WITH expected(name,tab,unique_flag,keys) AS (VALUES
 ('index_lower_um_user_name_um_tenant_id','um_user',true,'lower((um_user_name)::text),um_tenant_id'),
 ('idx_uu_lo_ui_uun_ti','um_user',false,'um_id,lower((um_user_name)::text),um_tenant_id'),
 ('um_user_id_index','um_user_attribute',false,'um_user_id'),
 ('um_attr_name_value_index','um_user_attribute',false,'um_attr_name,um_attr_value')
), actual AS (
 SELECT c.relname::text,t.relname::text,i.indisunique,
 (SELECT string_agg(pg_get_indexdef(i.indexrelid,k,false),',' ORDER BY k) FROM generate_series(1,i.indnatts::integer) k)
 FROM pg_index i JOIN pg_class c ON c.oid=i.indexrelid JOIN pg_class t ON t.oid=i.indrelid JOIN pg_namespace n ON n.oid=t.relnamespace JOIN pg_am a ON a.oid=c.relam
 WHERE n.nspname='public' AND NOT EXISTS (SELECT 1 FROM pg_constraint x WHERE x.conindid=i.indexrelid AND x.contype IN ('p','u','x'))
 AND i.indisvalid AND i.indisready AND i.indislive AND i.indpred IS NULL AND i.indnatts=i.indnkeyatts AND a.amname='btree'
 AND NOT i.indnullsnotdistinct AND NOT EXISTS (SELECT 1 FROM unnest(i.indoption) opt WHERE opt<>0)
 AND NOT EXISTS (
    SELECT 1
    FROM unnest(i.indclass::oid[], i.indcollation::oid[], i.indkey::smallint[]) WITH ORDINALITY
         AS k(opclass_oid, collation_oid, attnum, position)
    LEFT JOIN pg_opclass op ON op.oid = k.opclass_oid
    LEFT JOIN pg_namespace opn ON opn.oid = op.opcnamespace
    LEFT JOIN pg_attribute att ON att.attrelid = t.oid AND att.attnum = k.attnum
    WHERE opn.nspname IS DISTINCT FROM 'pg_catalog'
       OR op.opcname IS DISTINCT FROM CASE
           WHEN k.attnum = 0 OR att.atttypid = 'varchar'::regtype THEN 'text_ops'
           WHEN att.atttypid = 'integer'::regtype THEN 'int4_ops'
           ELSE '' END
       OR k.collation_oid IS DISTINCT FROM CASE
           WHEN k.attnum = 0 OR att.atttypid = 'varchar'::regtype
               THEN 'pg_catalog."default"'::regcollation::oid
           ELSE 0::oid END
 )
)
    SELECT NOT EXISTS ((SELECT *
    FROM expected
    EXCEPT ALL SELECT *
    FROM actual)
    UNION ALL (SELECT *
    FROM actual
    EXCEPT ALL SELECT *
    FROM expected))
    AND (SELECT count(*)
    FROM pg_index i
    JOIN pg_class t ON t.oid=i.indrelid
    JOIN pg_namespace n ON n.oid=t.relnamespace
    WHERE n.nspname='public'
    AND NOT EXISTS (SELECT 1
    FROM pg_constraint x
    WHERE x.conindid=i.indexrelid
    AND x.contype IN ('p','u','x')))=4;
SQL
}


verify_session_setting() (
    [ "$GUARD_VERIFIED" -eq 1 ] ||
        fatal "SQL execution is not authorized"

    [ "$#" -eq 4 ] ||
        fatal "Invalid session verification arguments"

    session_database="$1"
    session_username="$2"
    session_password="$3"
    session_check="$4"

    case "$session_check" in
        read-only)
            session_sql="
                SELECT
                    current_user = :'expected_user'
                    AND session_user = :'expected_user'
                    AND current_database() = :'expected_database'
                    AND current_setting(
                        'default_transaction_read_only'
                    ) = 'on'
                    AND current_setting(
                        'transaction_read_only'
                    ) = 'on'
                    AND current_setting(
                        'search_path'
                    ) = 'pg_catalog';
            "
            ;;

        timeouts)
            session_sql="
                SELECT
                    current_user = :'expected_user'
                    AND session_user = :'expected_user'
                    AND current_database() = :'expected_database'
                    AND current_setting(
                        'statement_timeout'
                    ) = '10s'
                    AND current_setting(
                        'lock_timeout'
                    ) = '3s';
            "
            ;;

        *)
            fatal "Unsupported session verification type"
            ;;
    esac

    # Observe the effective session configuration without
    # explicitly overriding the transaction access mode.
    if session_output="$(
        printf '%s\n' "$session_sql" |
            PGPASSWORD="$session_password" \
                psql -X -w -Atq \
                    -h 127.0.0.1 \
                    -p 5432 \
                    -U "$session_username" \
                    -d "$session_database" \
                    -v ON_ERROR_STOP=1 \
                    -v expected_user="$session_username" \
                    -v expected_database="$session_database" \
                    2>&1
    )" && [ "$session_output" = "t" ]; then
        unset session_password session_output

        exit 0
    fi

    unset session_password session_output

    exit 1
)

verify_all_session_settings() (
    [ "$GUARD_VERIFIED" -eq 1 ] ||
        fatal "SQL execution is not authorized"

    [ "$#" -eq 1 ] ||
        fatal "Invalid session verification arguments"

    session_check="$1"
    session_failed=0

    if ! verify_session_setting \
        postgres \
        "$POSTGRES_USER" \
        "$POSTGRES_PASSWORD" \
        "$session_check"
    then
        printf '[DETAIL] ADMIN session %s verification failed\n' \
            "$session_check" >&2

        session_failed=1
    fi

    if ! verify_session_setting \
        "$WSO2_IDENTITY_DB_NAME" \
        "$WSO2_IDENTITY_DB_USERNAME" \
        "$WSO2_IDENTITY_DB_PASSWORD" \
        "$session_check"
    then
        printf '[DETAIL] IDENTITY session %s verification failed\n' \
            "$session_check" >&2

        session_failed=1
    fi

    if ! verify_session_setting \
        "$WSO2_SHARED_DB_NAME" \
        "$WSO2_SHARED_DB_USERNAME" \
        "$WSO2_SHARED_DB_PASSWORD" \
        "$session_check"
    then
        printf '[DETAIL] SHARED session %s verification failed\n' \
            "$session_check" >&2

        session_failed=1
    fi

    if ! verify_session_setting \
        "$WSO2_AGENT_DB_NAME" \
        "$WSO2_AGENT_DB_USERNAME" \
        "$WSO2_AGENT_DB_PASSWORD" \
        "$session_check"
    then
        printf '[DETAIL] AGENT session %s verification failed\n' \
            "$session_check" >&2

        session_failed=1
    fi

    [ "$session_failed" -eq 0 ]
)


assert_environment_unset() {
    if printenv "$1" >/dev/null 2>&1; then
        printf '[DETAIL] Environment variable must be unset: %s\n' \
            "$1" >&2

        return 1
    fi

    return 0
}

assert_environment_value() (
    environment_name="$1"
    expected_value="$2"

    if ! actual_value="$(printenv "$environment_name" 2>/dev/null && printf x)"; then
        printf '[DETAIL] Environment variable is missing: %s\n' \
            "$environment_name" >&2

        exit 1
    fi

    if [ "$actual_value" != "$(printf '%s\nx' "$expected_value")" ]; then
        printf '[DETAIL] Unexpected environment value: %s\n' \
            "$environment_name" >&2

        exit 1
    fi

    exit 0
)

verify_connection_environment() (
    [ "$GUARD_VERIFIED" -eq 1 ] ||
        fatal "SQL execution is not authorized"

    environment_failed=0

    # Poison all inherited variables controlled by the sanitizer.
    export PGHOSTADDR=192.0.2.1
    export PGDATABASE=dbops_invalid_database
    export PGUSER=dbops_invalid_user
    export PGSERVICE=dbops_invalid_service
    export PGSERVICEFILE=/nonexistent/dbops-service.conf
    export PGSYSCONFDIR=/nonexistent/dbops-config
    export PGPASSWORD=dbops_invalid_password
    export PGOPTIONS="-c default_transaction_read_only=off"
    export PGDATESTYLE=SQL
    export PGGEQO=off
    export PGREQUIRESSL=1
    export PGSSLCERT=/nonexistent/dbops-client.crt
    export PGSSLKEY=/nonexistent/dbops-client.key
    export PGSSLROOTCERT=/nonexistent/dbops-root.crt
    export PGSSLCRL=/nonexistent/dbops-root.crl
    export PGSSLCRLDIR=/nonexistent/dbops-crl
    export PGSSLSNI=0
    export PGSSLMINPROTOCOLVERSION=TLSv1.3
    export PGSSLMAXPROTOCOLVERSION=TLSv1.3
    export PGKRBSRVNAME=dbops_invalid_kerberos
    export PGGSSLIB=dbops_invalid_gsslib
    export PGGSSDELEGATION=1
    export PGSSLNEGOTIATION=direct
    export PGSSLCERTMODE=require
    export PGSSLPASSWORD=dbops_invalid_ssl_password
    export PGSSLKEYLOGFILE=/nonexistent/dbops-ssl.log

    # Poison all controlled connection exports.
    export PGHOST=192.0.2.2
    export PGPORT=1
    export PGCONNECT_TIMEOUT=1
    export PGPASSFILE=/nonexistent/dbops-pgpass
    export PGREQUIREAUTH=trust
    export PGCHANNELBINDING=require
    export PGTARGETSESSIONATTRS=standby
    export PGLOADBALANCEHOSTS=random
    export PGSSLMODE=require
    export PGGSSENCMODE=require
    export PGCLIENTENCODING=LATIN1
    export PGTZ=Asia/Tokyo
    export PGAPPNAME=dbops_invalid_application

    # No database connection is permitted before sanitization.
    sanitize_connection_environment || exit 1

    # Verify the 25 variables that must remain absent.
    # PGOPTIONS is checked separately as a controlled export.
    for environment_name in \
        PGHOSTADDR \
        PGDATABASE \
        PGUSER \
        PGSERVICE \
        PGSERVICEFILE \
        PGSYSCONFDIR \
        PGPASSWORD \
        PGDATESTYLE \
        PGGEQO \
        PGREQUIRESSL \
        PGSSLCERT \
        PGSSLKEY \
        PGSSLROOTCERT \
        PGSSLCRL \
        PGSSLCRLDIR \
        PGSSLSNI \
        PGSSLMINPROTOCOLVERSION \
        PGSSLMAXPROTOCOLVERSION \
        PGKRBSRVNAME \
        PGGSSLIB \
        PGGSSDELEGATION \
        PGSSLNEGOTIATION \
        PGSSLCERTMODE \
        PGSSLPASSWORD \
        PGSSLKEYLOGFILE
    do
        assert_environment_unset "$environment_name" ||
            environment_failed=1
    done

    # Verify all 14 controlled connection exports.
    assert_environment_value PGHOST "127.0.0.1" ||
        environment_failed=1

    assert_environment_value PGPORT "5432" ||
        environment_failed=1

    assert_environment_value PGCONNECT_TIMEOUT "5" ||
        environment_failed=1

    assert_environment_value PGPASSFILE "/dev/null" ||
        environment_failed=1

    assert_environment_value PGREQUIREAUTH "scram-sha-256" ||
        environment_failed=1

    assert_environment_value PGCHANNELBINDING "disable" ||
        environment_failed=1

    assert_environment_value PGTARGETSESSIONATTRS "primary" ||
        environment_failed=1

    assert_environment_value PGLOADBALANCEHOSTS "disable" ||
        environment_failed=1

    assert_environment_value PGSSLMODE "disable" ||
        environment_failed=1

    assert_environment_value PGGSSENCMODE "disable" ||
        environment_failed=1

    assert_environment_value PGCLIENTENCODING "UTF8" ||
        environment_failed=1

    assert_environment_value PGTZ "UTC" ||
        environment_failed=1

    assert_environment_value \
        PGAPPNAME \
        "dbops-wso2-runtime-regression" ||
        environment_failed=1

    assert_environment_value \
        PGOPTIONS \
        "-c default_transaction_read_only=on -c statement_timeout=10000 -c lock_timeout=3000 -c search_path=pg_catalog" ||
        environment_failed=1

    # Fail closed before attempting any database connection.
    if [ "$environment_failed" -ne 0 ]; then
        printf '[DETAIL] Connection environment verification failed\n' >&2

        exit 1
    fi

    DATABASE=postgres

    # Verify the effective connection after sanitization.
    if environment_output="$(
        admin_sql 2>/dev/null <<'SQL'
SELECT
    current_user = session_user
    AND current_database() = 'postgres'
    AND inet_server_addr() = '127.0.0.1'::inet
    AND inet_server_port() = 5432
    AND inet_client_addr() = '127.0.0.1'::inet
    AND current_setting('default_transaction_read_only') = 'on'
    AND current_setting('transaction_read_only') = 'on'
    AND current_setting('statement_timeout') = '10s'
    AND current_setting('lock_timeout') = '3s'
    AND current_setting('search_path') = 'pg_catalog'
    AND current_setting('application_name') =
        'dbops-wso2-runtime-regression'
    AND current_setting('client_encoding') = 'UTF8'
    AND current_setting('TimeZone') = 'UTC';
SQL
    )" && [ "$environment_output" = "t" ]; then
        :
    else
        printf '[DETAIL] Sanitized connection verification failed\n' >&2

        exit 1
    fi

    # Independently confirm the authenticated administrator.
    if environment_user="$(
        printf '%s\n' 'SELECT current_user;' |
            admin_sql 2>/dev/null
    )" && [ "$environment_user" = "$POSTGRES_USER" ]; then
        exit 0
    fi

    printf '[DETAIL] Sanitized connection identity mismatch\n' >&2

    exit 1
)

verify_global() {
    DATABASE=postgres

    assert_sql "B34 SCRAM encryption" "scram-sha-256" <<'SQL'
SELECT current_setting('password_encryption');
SQL

    assert_sql "B35 Three SCRAM verifiers" "3" <<'SQL'
SELECT count(*)
FROM pg_authid
WHERE rolname IN (
    :'identity_user',
    :'shared_user',
    :'agent_user'
)
  AND rolpassword LIKE 'SCRAM-SHA-256$%';
SQL

    assert_sql "B36 Host authentication and HBA integrity" "t" <<'SQL'
SELECT
    NOT EXISTS (
        SELECT 1
        FROM pg_hba_file_rules
        WHERE error IS NOT NULL
    )
    AND EXISTS (
        SELECT 1
        FROM pg_hba_file_rules
        WHERE type LIKE 'host%'
    )
    AND NOT EXISTS (
        SELECT 1
        FROM pg_hba_file_rules
        WHERE type LIKE 'host%'
          AND auth_method IS DISTINCT FROM 'scram-sha-256'
    );
SQL

    if verify_all_session_settings read-only; then
        pass "B37 All authenticated sessions are read-only"
    else
        fail "B37 One or more sessions failed read-only verification"
    fi

    if verify_all_session_settings timeouts; then
        pass "B38 All authenticated sessions have bounded timeouts"
    else
        fail "B38 One or more sessions failed timeout verification"
    fi

    if verify_connection_environment; then
        pass "B39 Complete connection environment sanitization"
    else
        fail "B39 Complete connection environment sanitization"
    fi
}

main() {
    validate_environment
    verify_disposable_guard "$@"
    verify_database IDENTITY "$WSO2_IDENTITY_DB_NAME" "$WSO2_IDENTITY_DB_USERNAME" "$WSO2_IDENTITY_DB_PASSWORD" "$IDENTITY_OWNER" "$WSO2_SHARED_DB_NAME" "$WSO2_AGENT_DB_NAME"
    verify_database SHARED "$WSO2_SHARED_DB_NAME" "$WSO2_SHARED_DB_USERNAME" "$WSO2_SHARED_DB_PASSWORD" "$SHARED_OWNER" "$WSO2_IDENTITY_DB_NAME" "$WSO2_AGENT_DB_NAME"
    verify_database AGENT "$WSO2_AGENT_DB_NAME" "$WSO2_AGENT_DB_USERNAME" "$WSO2_AGENT_DB_PASSWORD" "$AGENT_OWNER" "$WSO2_IDENTITY_DB_NAME" "$WSO2_SHARED_DB_NAME"
    verify_agent
    verify_global
    TOTAL=$((PASSED + FAILED))
    section "RUNTIME PERMISSION SUMMARY"
    printf 'Expected    : %s\nTotal tests : %s\nPassed      : %s\nFailed      : %s\n' "$EXPECTED_TOTAL" "$TOTAL" "$PASSED" "$FAILED"
    [ "$TOTAL" -eq "$EXPECTED_TOTAL" ] && [ "$FAILED" -eq 0 ] || fatal "Runtime permission regression failed"
    printf '[OK] All runtime permission checks passed\n'
}
main "$@"
