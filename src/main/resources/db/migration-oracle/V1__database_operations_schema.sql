-- Oracle 26ai fresh-install baseline for the Database Operations METADATA database.
-- Equivalent to PostgreSQL V1, with Oracle-specific integrity and index handling.
-- Do not run this script against an operational target database.

CREATE TABLE db_project
(
    id             VARCHAR2(36 CHAR)           NOT NULL,
    project_code   VARCHAR2(64 CHAR)           NOT NULL,
    project_name   VARCHAR2(128 CHAR)          NOT NULL,
    owner_name     VARCHAR2(128 CHAR)          NOT NULL,
    status         VARCHAR2(16 CHAR)           NOT NULL,
    promotion_mode VARCHAR2(16 CHAR)           DEFAULT 'SEQUENTIAL' NOT NULL,
    created_by     VARCHAR2(128 CHAR)          NOT NULL,
    created_at     TIMESTAMP(6) WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at     TIMESTAMP(6) WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    row_version    NUMBER(10,0)                DEFAULT 0 NOT NULL CHECK (row_version BETWEEN -2147483648 AND 2147483647),
    CONSTRAINT pk_db_project PRIMARY KEY (id),
    CONSTRAINT uq_db_project_code UNIQUE (project_code),
    CONSTRAINT ck_db_project_status CHECK (status IN ('ACTIVE', 'INACTIVE')),
    CONSTRAINT ck_db_project_promotion CHECK (promotion_mode IN ('SEQUENTIAL', 'INDEPENDENT')),
    CONSTRAINT ck_db_project_row_version CHECK (row_version >= 0)
);

CREATE TABLE db_project_member
(
    id         VARCHAR2(36 CHAR)           NOT NULL,
    project_id VARCHAR2(36 CHAR)           NOT NULL,
    user_id    VARCHAR2(128 CHAR)          NOT NULL,
    role_code  VARCHAR2(32 CHAR)           NOT NULL,
    enabled    BOOLEAN                     DEFAULT TRUE NOT NULL,
    created_by VARCHAR2(128 CHAR)          NOT NULL,
    created_at TIMESTAMP(6) WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT pk_db_project_member PRIMARY KEY (id),
    CONSTRAINT uq_db_project_member_user UNIQUE (project_id, user_id),
    CONSTRAINT fk_db_project_member_project
        FOREIGN KEY (project_id) REFERENCES db_project (id),
    CONSTRAINT ck_db_project_member_role
        CHECK (role_code IN ('PROJECT_ADMIN', 'DBA', 'OPERATOR', 'VIEWER'))
);

CREATE TABLE db_environment
(
    code          VARCHAR2(16 CHAR)  NOT NULL,
    name          VARCHAR2(64 CHAR)  NOT NULL,
    description   VARCHAR2(128 CHAR) NOT NULL,
    sort_order    NUMBER(5,0)        NOT NULL CHECK (sort_order BETWEEN -32768 AND 32767),
    is_production BOOLEAN            DEFAULT FALSE NOT NULL,
    enabled       BOOLEAN            DEFAULT TRUE NOT NULL,
    CONSTRAINT pk_db_environment PRIMARY KEY (code),
    CONSTRAINT uq_db_environment_sort_order UNIQUE (sort_order),
    CONSTRAINT ck_db_environment_sort_order CHECK (sort_order > 0),
    CONSTRAINT ck_db_environment_nonproduction
        CHECK (code <> 'PROD' OR is_production = TRUE)
);

INSERT INTO db_environment (code, name, description, sort_order, is_production, enabled)
VALUES ('UAT', 'UAT', 'User acceptance testing', 1, FALSE, TRUE);

INSERT INTO db_environment (code, name, description, sort_order, is_production, enabled)
VALUES ('STAGE', 'Stage', 'Staging environment', 2, FALSE, TRUE);

INSERT INTO db_environment (code, name, description, sort_order, is_production, enabled)
VALUES ('STAGE2', 'Stage2', 'Secondary staging environment', 3, FALSE, TRUE);

INSERT INTO db_environment (code, name, description, sort_order, is_production, enabled)
VALUES ('STAGE3', 'Stage3', 'Additional staging environment', 4, FALSE, TRUE);

CREATE TABLE db_project_environment
(
    id                  VARCHAR2(36 CHAR)           NOT NULL,
    project_id          VARCHAR2(36 CHAR)           NOT NULL,
    environment_code    VARCHAR2(16 CHAR)           NOT NULL,
    enabled             BOOLEAN                     DEFAULT TRUE NOT NULL,
    promotion_order     NUMBER(5,0)                 CHECK (promotion_order BETWEEN -32768 AND 32767),
    approval_policy_ref VARCHAR2(128 CHAR),
    created_at          TIMESTAMP(6) WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at          TIMESTAMP(6) WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    row_version         NUMBER(10,0)                DEFAULT 0 NOT NULL CHECK (row_version BETWEEN -2147483648 AND 2147483647),
    CONSTRAINT pk_db_project_environment PRIMARY KEY (id),
    CONSTRAINT uq_db_project_environment UNIQUE (project_id, environment_code),
    CONSTRAINT uq_db_project_environment_id_project UNIQUE (id, project_id),
    CONSTRAINT fk_db_project_environment_project
        FOREIGN KEY (project_id) REFERENCES db_project (id),
    CONSTRAINT fk_db_project_environment_env
        FOREIGN KEY (environment_code) REFERENCES db_environment (code),
    CONSTRAINT ck_db_project_environment_order
        CHECK (promotion_order IS NULL OR promotion_order > 0),
    CONSTRAINT ck_db_project_environment_version CHECK (row_version >= 0)
);

-- PostgreSQL permits multiple NULL promotion orders per project.
-- Oracle omits all-NULL B-tree keys, so enforce uniqueness only for assigned orders.
CREATE UNIQUE INDEX uq_db_project_environment_order
    ON db_project_environment (
        CASE WHEN promotion_order IS NOT NULL THEN project_id END,
        promotion_order
    );

CREATE TABLE db_data_source
(
    id               VARCHAR2(36 CHAR)           NOT NULL,
    DATA_SOURCE      VARCHAR2(64 CHAR)           NOT NULL,
    data_source_name VARCHAR2(128 CHAR)          NOT NULL,
    engine           VARCHAR2(16 CHAR)           NOT NULL,
    description      VARCHAR2(500 CHAR),
    enabled          BOOLEAN                     DEFAULT TRUE NOT NULL,
    created_by       VARCHAR2(128 CHAR)          NOT NULL,
    created_at       TIMESTAMP(6) WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at       TIMESTAMP(6) WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    row_version      NUMBER(10,0)                DEFAULT 0 NOT NULL CHECK (row_version BETWEEN -2147483648 AND 2147483647),
    CONSTRAINT pk_db_data_source PRIMARY KEY (id),
    CONSTRAINT uq_db_data_source_code UNIQUE (DATA_SOURCE),
    CONSTRAINT uq_db_data_source_id_engine UNIQUE (id, engine),
    CONSTRAINT ck_db_data_source_engine CHECK (engine IN ('ORACLE', 'POSTGRESQL')),
    CONSTRAINT ck_db_data_source_version CHECK (row_version >= 0)
);

CREATE TABLE db_project_env_datasource
(
    id                     VARCHAR2(36 CHAR)           NOT NULL,
    project_environment_id VARCHAR2(36 CHAR)           NOT NULL,
    data_source_id         VARCHAR2(36 CHAR)           NOT NULL,
    schema_name            VARCHAR2(128 CHAR),
    jdbc_url               VARCHAR2(512 CHAR)          NOT NULL,
    secret_ref             VARCHAR2(256 CHAR)          NOT NULL,
    enabled                BOOLEAN                     DEFAULT TRUE NOT NULL,
    connection_timeout_ms  NUMBER(10,0)                DEFAULT 3000 NOT NULL CHECK (connection_timeout_ms BETWEEN -2147483648 AND 2147483647),
    validation_timeout_ms  NUMBER(10,0)                DEFAULT 3000 NOT NULL CHECK (validation_timeout_ms BETWEEN -2147483648 AND 2147483647),
    created_at             TIMESTAMP(6) WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at             TIMESTAMP(6) WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    row_version            NUMBER(10,0)                DEFAULT 0 NOT NULL CHECK (row_version BETWEEN -2147483648 AND 2147483647),
    CONSTRAINT pk_db_project_env_datasource PRIMARY KEY (id),
    CONSTRAINT uq_db_project_env_datasource
        UNIQUE (project_environment_id, data_source_id),
    CONSTRAINT uq_db_project_env_datasource_id_env
        UNIQUE (id, project_environment_id),
    CONSTRAINT fk_db_project_env_datasource_env
        FOREIGN KEY (project_environment_id) REFERENCES db_project_environment (id),
    CONSTRAINT fk_db_project_env_datasource_source
        FOREIGN KEY (data_source_id) REFERENCES db_data_source (id),
    CONSTRAINT ck_db_project_env_datasource_timeouts
        CHECK (connection_timeout_ms >= 250 AND validation_timeout_ms >= 250),
    CONSTRAINT ck_db_project_env_datasource_version CHECK (row_version >= 0)
);

CREATE TABLE db_activity_type
(
    id          VARCHAR2(36 CHAR)           NOT NULL,
    code        VARCHAR2(64 CHAR)           NOT NULL,
    name        VARCHAR2(128 CHAR)          NOT NULL,
    description VARCHAR2(500 CHAR),
    risk_class  VARCHAR2(16 CHAR)           DEFAULT 'STANDARD' NOT NULL,
    enabled     BOOLEAN                     DEFAULT TRUE NOT NULL,
    created_at  TIMESTAMP(6) WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at  TIMESTAMP(6) WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT pk_db_activity_type PRIMARY KEY (id),
    CONSTRAINT uq_db_activity_type_code UNIQUE (code),
    CONSTRAINT uq_db_activity_type_id_code UNIQUE (id, code),
    CONSTRAINT ck_db_activity_type_risk
        CHECK (risk_class IN ('LOW', 'STANDARD', 'HIGH', 'CRITICAL'))
);

CREATE TABLE db_sub_activity_type
(
    id               VARCHAR2(36 CHAR)           NOT NULL,
    activity_type_id VARCHAR2(36 CHAR)           NOT NULL,
    code             VARCHAR2(64 CHAR)           NOT NULL,
    name             VARCHAR2(128 CHAR)          NOT NULL,
    description      VARCHAR2(500 CHAR),
    risk_class       VARCHAR2(16 CHAR)           DEFAULT 'STANDARD' NOT NULL,
    enabled          BOOLEAN                     DEFAULT TRUE NOT NULL,
    created_at       TIMESTAMP(6) WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at       TIMESTAMP(6) WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT pk_db_sub_activity_type PRIMARY KEY (id),
    CONSTRAINT uq_db_sub_activity_type_code UNIQUE (activity_type_id, code),
    CONSTRAINT uq_db_sub_activity_type_parent UNIQUE (id, activity_type_id),
    CONSTRAINT fk_db_sub_activity_type_parent
        FOREIGN KEY (activity_type_id) REFERENCES db_activity_type (id),
    CONSTRAINT ck_db_sub_activity_type_risk
        CHECK (risk_class IN ('LOW', 'STANDARD', 'HIGH', 'CRITICAL'))
);

CREATE TABLE db_activity_template
(
    id                   VARCHAR2(36 CHAR)           NOT NULL,
    code                 VARCHAR2(64 CHAR)           NOT NULL,
    name                 VARCHAR2(128 CHAR)          NOT NULL,
    description          VARCHAR2(500 CHAR),
    activity_type_id     VARCHAR2(36 CHAR)           NOT NULL,
    sub_activity_type_id VARCHAR2(36 CHAR),
    enabled              BOOLEAN                     DEFAULT TRUE NOT NULL,
    created_by           VARCHAR2(128 CHAR)          NOT NULL,
    created_at           TIMESTAMP(6) WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at           TIMESTAMP(6) WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    row_version          NUMBER(10,0)                DEFAULT 0 NOT NULL CHECK (row_version BETWEEN -2147483648 AND 2147483647),
    CONSTRAINT pk_db_activity_template PRIMARY KEY (id),
    CONSTRAINT uq_db_activity_template_code UNIQUE (code),
    CONSTRAINT fk_db_activity_template_type
        FOREIGN KEY (activity_type_id) REFERENCES db_activity_type (id),
    CONSTRAINT fk_db_activity_template_subtype
        FOREIGN KEY (sub_activity_type_id, activity_type_id)
            REFERENCES db_sub_activity_type (id, activity_type_id),
    CONSTRAINT ck_db_activity_template_version CHECK (row_version >= 0)
);

CREATE TABLE db_activity_template_version
(
    id                     VARCHAR2(36 CHAR)           NOT NULL,
    template_id            VARCHAR2(36 CHAR)           NOT NULL,
    version_number         NUMBER(10,0)                NOT NULL CHECK (version_number BETWEEN -2147483648 AND 2147483647),
    configuration_document CLOB                        NOT NULL,
    content_sha256         CHAR(64)                    NOT NULL,
    created_by             VARCHAR2(128 CHAR)          NOT NULL,
    created_at             TIMESTAMP(6) WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT pk_db_activity_template_version PRIMARY KEY (id),
    CONSTRAINT uq_db_activity_template_version UNIQUE (template_id, version_number),
    CONSTRAINT fk_db_activity_template_version_template
        FOREIGN KEY (template_id) REFERENCES db_activity_template (id),
    CONSTRAINT ck_db_activity_template_version_number CHECK (version_number > 0),
    CONSTRAINT ck_db_activity_template_sha CHECK (REGEXP_LIKE(content_sha256, '^[0-9a-fA-F]{64}$', 'c'))
);

CREATE TABLE db_activity
(
    id                   VARCHAR2(36 CHAR)           NOT NULL,
    activity_code        VARCHAR2(32 CHAR)           NOT NULL,
    project_id           VARCHAR2(36 CHAR)           NOT NULL,
    activity_type_id     VARCHAR2(36 CHAR)           NOT NULL,
    sub_activity_type_id VARCHAR2(36 CHAR),
    template_version_id  VARCHAR2(36 CHAR),
    activity_name        VARCHAR2(128 CHAR)          NOT NULL,
    change_reference     VARCHAR2(128 CHAR)          NOT NULL,
    description          VARCHAR2(2000 CHAR),
    priority             VARCHAR2(16 CHAR)           DEFAULT 'MEDIUM' NOT NULL,
    status               VARCHAR2(24 CHAR)           DEFAULT 'DRAFT' NOT NULL,
    execution_mode       VARCHAR2(16 CHAR)           DEFAULT 'SEQUENTIAL' NOT NULL,
    requested_by         VARCHAR2(128 CHAR)          NOT NULL,
    created_at           TIMESTAMP(6) WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at           TIMESTAMP(6) WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    row_version          NUMBER(10,0)                DEFAULT 0 NOT NULL CHECK (row_version BETWEEN -2147483648 AND 2147483647),
    CONSTRAINT pk_db_activity PRIMARY KEY (id),
    CONSTRAINT uq_db_activity_code UNIQUE (activity_code),
    CONSTRAINT uq_db_activity_id_project UNIQUE (id, project_id),
    CONSTRAINT fk_db_activity_project FOREIGN KEY (project_id) REFERENCES db_project (id),
    CONSTRAINT fk_db_activity_type FOREIGN KEY (activity_type_id) REFERENCES db_activity_type (id),
    CONSTRAINT fk_db_activity_subtype
        FOREIGN KEY (sub_activity_type_id, activity_type_id)
            REFERENCES db_sub_activity_type (id, activity_type_id),
    CONSTRAINT fk_db_activity_template_version
        FOREIGN KEY (template_version_id) REFERENCES db_activity_template_version (id),
    CONSTRAINT ck_db_activity_priority CHECK (priority IN ('LOW', 'MEDIUM', 'HIGH')),
    CONSTRAINT ck_db_activity_status
        CHECK (status IN ('DRAFT', 'SUBMITTED', 'PENDING_APPROVAL', 'APPROVED', 'REJECTED',
                          'IN_PROGRESS', 'COMPLETED', 'PARTIALLY_COMPLETED', 'FAILED', 'CANCELLED')),
    CONSTRAINT ck_db_activity_execution_mode CHECK (execution_mode IN ('SEQUENTIAL', 'INDEPENDENT')),
    CONSTRAINT ck_db_activity_version CHECK (row_version >= 0)
);

CREATE TABLE db_activity_env
(
    id                     VARCHAR2(36 CHAR)           NOT NULL,
    activity_id            VARCHAR2(36 CHAR)           NOT NULL,
    project_id             VARCHAR2(36 CHAR)           NOT NULL,
    project_environment_id VARCHAR2(36 CHAR)           NOT NULL,
    execution_order        NUMBER(5,0)                 NOT NULL CHECK (execution_order BETWEEN -32768 AND 32767),
    status                 VARCHAR2(16 CHAR)           DEFAULT 'PENDING' NOT NULL,
    approval_policy_ref    VARCHAR2(128 CHAR),
    created_at             TIMESTAMP(6) WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT pk_db_activity_env PRIMARY KEY (id),
    CONSTRAINT uq_db_activity_env UNIQUE (activity_id, project_environment_id),
    CONSTRAINT uq_db_activity_env_order UNIQUE (activity_id, execution_order),
    CONSTRAINT uq_db_activity_env_id_environment UNIQUE (id, project_environment_id),
    CONSTRAINT fk_db_activity_env_activity_project
        FOREIGN KEY (activity_id, project_id) REFERENCES db_activity (id, project_id),
    CONSTRAINT fk_db_activity_env_project_environment
        FOREIGN KEY (project_environment_id, project_id)
            REFERENCES db_project_environment (id, project_id),
    CONSTRAINT ck_db_activity_env_order CHECK (execution_order > 0),
    CONSTRAINT ck_db_activity_env_status
        CHECK (status IN ('PENDING', 'READY', 'BLOCKED', 'RUNNING', 'COMPLETED', 'FAILED', 'SKIPPED'))
);

CREATE TABLE db_activity_env_source
(
    id                        VARCHAR2(36 CHAR)           NOT NULL,
    activity_env_id           VARCHAR2(36 CHAR)           NOT NULL,
    project_environment_id    VARCHAR2(36 CHAR)           NOT NULL,
    project_env_datasource_id VARCHAR2(36 CHAR)           NOT NULL,
    execution_order           NUMBER(5,0)                 NOT NULL CHECK (execution_order BETWEEN -32768 AND 32767),
    required                  BOOLEAN                     DEFAULT TRUE NOT NULL,
    status                    VARCHAR2(24 CHAR)           DEFAULT 'PENDING' NOT NULL,
    created_at                TIMESTAMP(6) WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT pk_db_activity_env_source PRIMARY KEY (id),
    CONSTRAINT uq_db_activity_env_source UNIQUE (activity_env_id, project_env_datasource_id),
    CONSTRAINT uq_db_activity_env_source_id UNIQUE (id, activity_env_id),
    CONSTRAINT fk_db_activity_env_source_activity_env
        FOREIGN KEY (activity_env_id, project_environment_id)
            REFERENCES db_activity_env (id, project_environment_id),
    CONSTRAINT fk_db_activity_env_source_mapping
        FOREIGN KEY (project_env_datasource_id, project_environment_id)
            REFERENCES db_project_env_datasource (id, project_environment_id),
    CONSTRAINT ck_db_activity_env_source_order CHECK (execution_order > 0),
    CONSTRAINT ck_db_activity_env_source_status
        CHECK (status IN ('PENDING', 'PRECHECK_RUNNING', 'PRECHECK_FAILED', 'BACKUP_RUNNING',
                          'BACKUP_COMPLETED', 'EXECUTING', 'VERIFYING', 'COMPLETED', 'FAILED',
                          'CANCEL_REQUESTED', 'CANCELLED'))
);

CREATE TABLE db_activity_env_source_dependency
(
    source_id            VARCHAR2(36 CHAR) NOT NULL,
    depends_on_source_id VARCHAR2(36 CHAR) NOT NULL,
    CONSTRAINT pk_db_activity_env_source_dependency PRIMARY KEY (source_id, depends_on_source_id),
    CONSTRAINT fk_db_activity_source_dependency_source
        FOREIGN KEY (source_id) REFERENCES db_activity_env_source (id),
    CONSTRAINT fk_db_activity_source_dependency_parent
        FOREIGN KEY (depends_on_source_id) REFERENCES db_activity_env_source (id),
    CONSTRAINT ck_db_activity_source_no_self_dependency CHECK (source_id <> depends_on_source_id)
);

CREATE TABLE db_script_package
(
    id           VARCHAR2(36 CHAR)           NOT NULL,
    package_code VARCHAR2(64 CHAR)           NOT NULL,
    name         VARCHAR2(128 CHAR)          NOT NULL,
    description  VARCHAR2(500 CHAR),
    owner_id     VARCHAR2(128 CHAR)          NOT NULL,
    created_at   TIMESTAMP(6) WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    updated_at   TIMESTAMP(6) WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT pk_db_script_package PRIMARY KEY (id),
    CONSTRAINT uq_db_script_package_code UNIQUE (package_code)
);

CREATE TABLE db_script_package_version
(
    id             VARCHAR2(36 CHAR)           NOT NULL,
    package_id     VARCHAR2(36 CHAR)           NOT NULL,
    version_number VARCHAR2(32 CHAR)           NOT NULL,
    status         VARCHAR2(16 CHAR)           DEFAULT 'DRAFT' NOT NULL,
    content_sha256 CHAR(64),
    created_by     VARCHAR2(128 CHAR)          NOT NULL,
    created_at     TIMESTAMP(6) WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    validated_at   TIMESTAMP(6) WITH TIME ZONE,
    CONSTRAINT pk_db_script_package_version PRIMARY KEY (id),
    CONSTRAINT uq_db_script_package_version UNIQUE (package_id, version_number),
    CONSTRAINT uq_db_script_package_version_id UNIQUE (id, package_id),
    CONSTRAINT fk_db_script_package_version_package
        FOREIGN KEY (package_id) REFERENCES db_script_package (id),
    CONSTRAINT ck_db_script_package_version_status CHECK (status IN ('DRAFT', 'VALIDATED', 'APPROVED', 'RETIRED')),
    CONSTRAINT ck_db_script_package_version_sha
        CHECK (content_sha256 IS NULL OR REGEXP_LIKE(content_sha256, '^[0-9a-fA-F]{64}$', 'c'))
);

CREATE TABLE db_script
(
    id                 VARCHAR2(36 CHAR)           NOT NULL,
    package_version_id VARCHAR2(36 CHAR)           NOT NULL,
    script_code        VARCHAR2(64 CHAR)           NOT NULL,
    script_name        VARCHAR2(128 CHAR)          NOT NULL,
    script_type        VARCHAR2(16 CHAR)           NOT NULL,
    sql_content        CLOB                        NOT NULL,
    content_sha256     CHAR(64)                    NOT NULL,
    execution_order    NUMBER(5,0)                 NOT NULL CHECK (execution_order BETWEEN -32768 AND 32767),
    transaction_mode   VARCHAR2(16 CHAR)           DEFAULT 'AUTO_COMMIT' NOT NULL,
    timeout_seconds    NUMBER(10,0)                DEFAULT 300 NOT NULL CHECK (timeout_seconds BETWEEN -2147483648 AND 2147483647),
    error_policy       VARCHAR2(16 CHAR)           DEFAULT 'STOP' NOT NULL,
    description        VARCHAR2(500 CHAR),
    created_at         TIMESTAMP(6) WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT pk_db_script PRIMARY KEY (id),
    CONSTRAINT uq_db_script_code UNIQUE (package_version_id, script_code),
    CONSTRAINT uq_db_script_id_package UNIQUE (id, package_version_id),
    CONSTRAINT fk_db_script_package_version
        FOREIGN KEY (package_version_id) REFERENCES db_script_package_version (id),
    CONSTRAINT ck_db_script_type CHECK (script_type IN
                                        ('BACKUP', 'EXECUTION', 'VERIFICATION', 'ROLLBACK', 'COMPARISON')),
    CONSTRAINT ck_db_script_sha CHECK (REGEXP_LIKE(content_sha256, '^[0-9a-fA-F]{64}$', 'c')),
    CONSTRAINT ck_db_script_order CHECK (execution_order > 0),
    CONSTRAINT ck_db_script_timeout CHECK (timeout_seconds BETWEEN 1 AND 86400),
    CONSTRAINT ck_db_script_transaction CHECK (transaction_mode IN ('AUTO_COMMIT', 'MANUAL')),
    CONSTRAINT ck_db_script_error_policy CHECK (error_policy IN ('STOP', 'CONTINUE'))
);

CREATE TABLE db_script_parameter
(
    id             VARCHAR2(36 CHAR)   NOT NULL,
    script_id      VARCHAR2(36 CHAR)   NOT NULL,
    parameter_name VARCHAR2(128 CHAR)  NOT NULL,
    data_type      VARCHAR2(16 CHAR)   NOT NULL,
    required       BOOLEAN             DEFAULT TRUE NOT NULL,
    default_value  VARCHAR2(1000 CHAR),
    sensitive      BOOLEAN             DEFAULT FALSE NOT NULL,
    description    VARCHAR2(500 CHAR),
    CONSTRAINT pk_db_script_parameter PRIMARY KEY (id),
    CONSTRAINT uq_db_script_parameter UNIQUE (script_id, parameter_name),
    CONSTRAINT fk_db_script_parameter_script FOREIGN KEY (script_id) REFERENCES db_script (id),
    CONSTRAINT ck_db_script_parameter_type
        CHECK (data_type IN ('STRING', 'INTEGER', 'DECIMAL', 'BOOLEAN', 'DATE', 'TIMESTAMP'))
);

CREATE TABLE db_script_dependency
(
    script_id            VARCHAR2(36 CHAR) NOT NULL,
    depends_on_script_id VARCHAR2(36 CHAR) NOT NULL,
    CONSTRAINT pk_db_script_dependency PRIMARY KEY (script_id, depends_on_script_id),
    CONSTRAINT fk_db_script_dependency_script FOREIGN KEY (script_id) REFERENCES db_script (id),
    CONSTRAINT fk_db_script_dependency_parent
        FOREIGN KEY (depends_on_script_id) REFERENCES db_script (id),
    CONSTRAINT ck_db_script_no_self_dependency CHECK (script_id <> depends_on_script_id)
);

CREATE TABLE db_activity_script_package_assignment
(
    id                     VARCHAR2(36 CHAR)           NOT NULL,
    activity_env_source_id VARCHAR2(36 CHAR)           NOT NULL,
    package_version_id     VARCHAR2(36 CHAR)           NOT NULL,
    assignment_mode        VARCHAR2(16 CHAR)           DEFAULT 'PER_SOURCE' NOT NULL,
    assigned_by            VARCHAR2(128 CHAR)          NOT NULL,
    assigned_at            TIMESTAMP(6) WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT pk_db_activity_script_package_assignment PRIMARY KEY (id),
    CONSTRAINT uq_db_activity_script_package_assignment UNIQUE
        (activity_env_source_id, package_version_id),
    CONSTRAINT fk_db_activity_script_assignment_source
        FOREIGN KEY (activity_env_source_id) REFERENCES db_activity_env_source (id),
    CONSTRAINT fk_db_activity_script_assignment_version
        FOREIGN KEY (package_version_id) REFERENCES db_script_package_version (id),
    CONSTRAINT ck_db_activity_script_assignment_mode
        CHECK (assignment_mode IN ('PER_SOURCE', 'SHARED', 'TEMPLATE'))
);

CREATE TABLE db_activity_approval
(
    id                       VARCHAR2(36 CHAR)           NOT NULL,
    activity_id              VARCHAR2(36 CHAR)           NOT NULL,
    approval_request_id      VARCHAR2(128 CHAR)          NOT NULL,
    approval_status          VARCHAR2(16 CHAR)           NOT NULL,
    requested_by             VARCHAR2(128 CHAR)          NOT NULL,
    submitted_at             TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    decided_at               TIMESTAMP(6) WITH TIME ZONE,
    approved_snapshot_sha256 CHAR(64)                    NOT NULL,
    correlation_id           VARCHAR2(128 CHAR),
    CONSTRAINT pk_db_activity_approval PRIMARY KEY (id),
    CONSTRAINT uq_db_activity_approval_request UNIQUE (approval_request_id),
    CONSTRAINT fk_db_activity_approval_activity FOREIGN KEY (activity_id) REFERENCES db_activity (id),
    CONSTRAINT ck_db_activity_approval_status CHECK (approval_status IN ('PENDING', 'APPROVED', 'REJECTED', 'CANCELLED')),
    CONSTRAINT ck_db_activity_approval_sha CHECK (REGEXP_LIKE(approved_snapshot_sha256, '^[0-9a-fA-F]{64}$', 'c'))
);

CREATE TABLE db_execution
(
    id                       VARCHAR2(36 CHAR)           NOT NULL,
    activity_id              VARCHAR2(36 CHAR)           NOT NULL,
    attempt_number           NUMBER(10,0)                DEFAULT 1 NOT NULL CHECK (attempt_number BETWEEN -2147483648 AND 2147483647),
    idempotency_key          VARCHAR2(128 CHAR)          NOT NULL,
    requested_by             VARCHAR2(128 CHAR)          NOT NULL,
    status                   VARCHAR2(24 CHAR)           DEFAULT 'PENDING' NOT NULL,
    execution_mode           VARCHAR2(16 CHAR)           NOT NULL,
    approved_snapshot_sha256 CHAR(64)                    NOT NULL,
    requested_at             TIMESTAMP(6) WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    started_at               TIMESTAMP(6) WITH TIME ZONE,
    ended_at                 TIMESTAMP(6) WITH TIME ZONE,
    correlation_id           VARCHAR2(128 CHAR),
    CONSTRAINT pk_db_execution PRIMARY KEY (id),
    CONSTRAINT uq_db_execution_idempotency UNIQUE (requested_by, idempotency_key),
    CONSTRAINT uq_db_execution_activity_attempt UNIQUE (activity_id, attempt_number),
    CONSTRAINT fk_db_execution_activity FOREIGN KEY (activity_id) REFERENCES db_activity (id),
    CONSTRAINT ck_db_execution_attempt CHECK (attempt_number > 0),
    CONSTRAINT ck_db_execution_status CHECK (status IN ('PENDING', 'PRECHECK_RUNNING', 'READY', 'RUNNING', 'COMPLETED',
                                                        'PARTIALLY_COMPLETED', 'FAILED', 'CANCEL_REQUESTED',
                                                        'CANCELLED')),
    CONSTRAINT ck_db_execution_mode CHECK (execution_mode IN ('SEQUENTIAL', 'INDEPENDENT')),
    CONSTRAINT ck_db_execution_sha CHECK (REGEXP_LIKE(approved_snapshot_sha256, '^[0-9a-fA-F]{64}$', 'c'))
);

CREATE TABLE db_environment_execution
(
    id              VARCHAR2(36 CHAR)           NOT NULL,
    execution_id    VARCHAR2(36 CHAR)           NOT NULL,
    activity_env_id VARCHAR2(36 CHAR)           NOT NULL,
    status          VARCHAR2(16 CHAR)           DEFAULT 'PENDING' NOT NULL,
    execution_order NUMBER(5,0)                 NOT NULL CHECK (execution_order BETWEEN -32768 AND 32767),
    started_at      TIMESTAMP(6) WITH TIME ZONE,
    ended_at        TIMESTAMP(6) WITH TIME ZONE,
    CONSTRAINT pk_db_environment_execution PRIMARY KEY (id),
    CONSTRAINT uq_db_environment_execution UNIQUE (execution_id, activity_env_id),
    CONSTRAINT uq_db_environment_execution_id UNIQUE (id, execution_id),
    CONSTRAINT fk_db_environment_execution_execution FOREIGN KEY (execution_id) REFERENCES db_execution (id),
    CONSTRAINT fk_db_environment_execution_activity_env FOREIGN KEY (activity_env_id) REFERENCES db_activity_env (id),
    CONSTRAINT ck_db_environment_execution_status CHECK (status IN
                                                         ('PENDING', 'READY', 'BLOCKED', 'RUNNING', 'COMPLETED',
                                                          'FAILED', 'SKIPPED')),
    CONSTRAINT ck_db_environment_execution_order CHECK (execution_order > 0)
);

CREATE TABLE db_target_execution
(
    id                       VARCHAR2(36 CHAR)           NOT NULL,
    environment_execution_id VARCHAR2(36 CHAR)           NOT NULL,
    activity_env_source_id   VARCHAR2(36 CHAR)           NOT NULL,
    status                   VARCHAR2(24 CHAR)           DEFAULT 'PENDING' NOT NULL,
    worker_id                VARCHAR2(128 CHAR),
    queue_job_id             VARCHAR2(128 CHAR),
    attempt_number           NUMBER(10,0)                DEFAULT 1 NOT NULL CHECK (attempt_number BETWEEN -2147483648 AND 2147483647),
    precheck_result          VARCHAR2(16 CHAR),
    started_at               TIMESTAMP(6) WITH TIME ZONE,
    ended_at                 TIMESTAMP(6) WITH TIME ZONE,
    result_summary           VARCHAR2(2000 CHAR),
    CONSTRAINT pk_db_target_execution PRIMARY KEY (id),
    CONSTRAINT uq_db_target_execution_source UNIQUE (environment_execution_id, activity_env_source_id, attempt_number),
    CONSTRAINT fk_db_target_execution_environment FOREIGN KEY (environment_execution_id) REFERENCES db_environment_execution (id),
    CONSTRAINT fk_db_target_execution_source FOREIGN KEY (activity_env_source_id) REFERENCES db_activity_env_source (id),
    CONSTRAINT ck_db_target_execution_status CHECK (status IN
                                                    ('PENDING', 'PRECHECK_RUNNING', 'PRECHECK_FAILED', 'BACKUP_RUNNING',
                                                     'BACKUP_COMPLETED', 'EXECUTING', 'VERIFYING', 'COMPLETED',
                                                     'FAILED', 'CANCEL_REQUESTED', 'CANCELLED')),
    CONSTRAINT ck_db_target_execution_precheck CHECK (precheck_result IS NULL OR precheck_result IN ('PASSED', 'FAILED')),
    CONSTRAINT ck_db_target_execution_attempt CHECK (attempt_number > 0)
);

CREATE TABLE db_execution_step
(
    id                  VARCHAR2(36 CHAR)           NOT NULL,
    target_execution_id VARCHAR2(36 CHAR)           NOT NULL,
    script_id           VARCHAR2(36 CHAR)           NOT NULL,
    step_order          NUMBER(5,0)                 NOT NULL CHECK (step_order BETWEEN -32768 AND 32767),
    status              VARCHAR2(16 CHAR)           DEFAULT 'PENDING' NOT NULL,
    started_at          TIMESTAMP(6) WITH TIME ZONE,
    ended_at            TIMESTAMP(6) WITH TIME ZONE,
    duration_ms         NUMBER(19,0)                CHECK (duration_ms BETWEEN -9223372036854775808 AND 9223372036854775807),
    rows_affected       NUMBER(19,0)                CHECK (rows_affected BETWEEN -9223372036854775808 AND 9223372036854775807),
    error_code          VARCHAR2(64 CHAR),
    error_summary       VARCHAR2(2000 CHAR),
    result_artifact_key VARCHAR2(512 CHAR),
    CONSTRAINT pk_db_execution_step PRIMARY KEY (id),
    CONSTRAINT uq_db_execution_step_order UNIQUE (target_execution_id, step_order),
    CONSTRAINT fk_db_execution_step_target FOREIGN KEY (target_execution_id) REFERENCES db_target_execution (id),
    CONSTRAINT fk_db_execution_step_script FOREIGN KEY (script_id) REFERENCES db_script (id),
    CONSTRAINT ck_db_execution_step_status CHECK (status IN ('PENDING', 'RUNNING', 'SUCCESS', 'FAILED', 'SKIPPED')),
    CONSTRAINT ck_db_execution_step_order CHECK (step_order > 0),
    CONSTRAINT ck_db_execution_step_duration CHECK (duration_ms IS NULL OR duration_ms >= 0)
);

CREATE TABLE db_execution_parameter
(
    id                 VARCHAR2(36 CHAR)  NOT NULL,
    execution_step_id  VARCHAR2(36 CHAR)  NOT NULL,
    parameter_name     VARCHAR2(128 CHAR) NOT NULL,
    data_type          VARCHAR2(16 CHAR)  NOT NULL,
    sensitive          BOOLEAN            DEFAULT FALSE NOT NULL,
    value_ciphertext   CLOB,
    encryption_key_ref VARCHAR2(256 CHAR),
    value_sha256       CHAR(64),
    CONSTRAINT pk_db_execution_parameter PRIMARY KEY (id),
    CONSTRAINT uq_db_execution_parameter UNIQUE (execution_step_id, parameter_name),
    CONSTRAINT fk_db_execution_parameter_step FOREIGN KEY (execution_step_id) REFERENCES db_execution_step (id),
    CONSTRAINT ck_db_execution_parameter_type CHECK (data_type IN
                                                     ('STRING', 'INTEGER', 'DECIMAL', 'BOOLEAN', 'DATE', 'TIMESTAMP')),
    CONSTRAINT ck_db_execution_parameter_sensitive
        CHECK ((sensitive = FALSE AND value_ciphertext IS NULL AND encryption_key_ref IS NULL)
            OR (sensitive = TRUE AND value_ciphertext IS NOT NULL AND encryption_key_ref IS NOT NULL))
);

CREATE TABLE db_execution_event
(
    id                  VARCHAR2(36 CHAR)           NOT NULL,
    target_execution_id VARCHAR2(36 CHAR)           NOT NULL,
    event_type          VARCHAR2(64 CHAR)           NOT NULL,
    event_at            TIMESTAMP(6) WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    correlation_id      VARCHAR2(128 CHAR),
    details_redacted    VARCHAR2(2000 CHAR),
    CONSTRAINT pk_db_execution_event PRIMARY KEY (id),
    CONSTRAINT fk_db_execution_event_target FOREIGN KEY (target_execution_id) REFERENCES db_target_execution (id)
);

CREATE TABLE db_backup
(
    id                  VARCHAR2(36 CHAR)           NOT NULL,
    target_execution_id VARCHAR2(36 CHAR)           NOT NULL,
    backup_type         VARCHAR2(24 CHAR)           NOT NULL,
    status              VARCHAR2(16 CHAR)           DEFAULT 'PENDING' NOT NULL,
    storage_object_key  VARCHAR2(1024 CHAR)         NOT NULL,
    size_bytes          NUMBER(19,0)                CHECK (size_bytes BETWEEN -9223372036854775808 AND 9223372036854775807),
    record_count        NUMBER(19,0)                CHECK (record_count BETWEEN -9223372036854775808 AND 9223372036854775807),
    checksum_sha256     CHAR(64),
    created_by          VARCHAR2(128 CHAR)          NOT NULL,
    created_at          TIMESTAMP(6) WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    verified_at         TIMESTAMP(6) WITH TIME ZONE,
    expires_at          TIMESTAMP(6) WITH TIME ZONE,
    CONSTRAINT pk_db_backup PRIMARY KEY (id),
    CONSTRAINT uq_db_backup_object UNIQUE (storage_object_key),
    CONSTRAINT fk_db_backup_target_execution FOREIGN KEY (target_execution_id) REFERENCES db_target_execution (id),
    CONSTRAINT ck_db_backup_type CHECK (backup_type IN ('TABLE', 'RECORD', 'FULL_EXPORT', 'SQL', 'CSV')),
    CONSTRAINT ck_db_backup_status CHECK (status IN
                                          ('PENDING', 'RUNNING', 'COMPLETED', 'VERIFIED', 'FAILED', 'EXPIRED')),
    CONSTRAINT ck_db_backup_size CHECK (size_bytes IS NULL OR size_bytes >= 0),
    CONSTRAINT ck_db_backup_record_count CHECK (record_count IS NULL OR record_count >= 0),
    CONSTRAINT ck_db_backup_sha CHECK (checksum_sha256 IS NULL OR REGEXP_LIKE(checksum_sha256, '^[0-9a-fA-F]{64}$', 'c'))
);

CREATE TABLE db_recovery
(
    id                       VARCHAR2(36 CHAR)           NOT NULL,
    recovery_code            VARCHAR2(32 CHAR)           NOT NULL,
    originating_execution_id VARCHAR2(36 CHAR)           NOT NULL,
    status                   VARCHAR2(24 CHAR)           DEFAULT 'DRAFT' NOT NULL,
    reason                   VARCHAR2(2000 CHAR)         NOT NULL,
    requested_by             VARCHAR2(128 CHAR)          NOT NULL,
    validation_sha256        CHAR(64),
    requested_at             TIMESTAMP(6) WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    started_at               TIMESTAMP(6) WITH TIME ZONE,
    ended_at                 TIMESTAMP(6) WITH TIME ZONE,
    CONSTRAINT pk_db_recovery PRIMARY KEY (id),
    CONSTRAINT uq_db_recovery_code UNIQUE (recovery_code),
    CONSTRAINT fk_db_recovery_execution FOREIGN KEY (originating_execution_id) REFERENCES db_execution (id),
    CONSTRAINT ck_db_recovery_status CHECK (status IN ('DRAFT', 'PENDING_APPROVAL', 'APPROVED', 'RUNNING', 'VERIFYING',
                                                       'COMPLETED', 'FAILED', 'CANCELLED')),
    CONSTRAINT ck_db_recovery_sha CHECK (validation_sha256 IS NULL OR REGEXP_LIKE(validation_sha256, '^[0-9a-fA-F]{64}$', 'c'))
);

CREATE TABLE db_recovery_target
(
    id                          VARCHAR2(36 CHAR)           NOT NULL,
    recovery_id                 VARCHAR2(36 CHAR)           NOT NULL,
    target_execution_id         VARCHAR2(36 CHAR)           NOT NULL,
    backup_id                   VARCHAR2(36 CHAR),
    recovery_package_version_id VARCHAR2(36 CHAR),
    recovery_mode               VARCHAR2(24 CHAR)           NOT NULL,
    status                      VARCHAR2(16 CHAR)           DEFAULT 'PENDING' NOT NULL,
    result_sha256               CHAR(64),
    started_at                  TIMESTAMP(6) WITH TIME ZONE,
    ended_at                    TIMESTAMP(6) WITH TIME ZONE,
    CONSTRAINT pk_db_recovery_target PRIMARY KEY (id),
    CONSTRAINT fk_db_recovery_target_recovery FOREIGN KEY (recovery_id) REFERENCES db_recovery (id),
    CONSTRAINT fk_db_recovery_target_execution FOREIGN KEY (target_execution_id) REFERENCES db_target_execution (id),
    CONSTRAINT fk_db_recovery_target_backup FOREIGN KEY (backup_id) REFERENCES db_backup (id),
    CONSTRAINT fk_db_recovery_target_package FOREIGN KEY (recovery_package_version_id) REFERENCES db_script_package_version (id),
    CONSTRAINT ck_db_recovery_target_method
        CHECK ((backup_id IS NOT NULL AND recovery_package_version_id IS NULL)
            OR (backup_id IS NULL AND recovery_package_version_id IS NOT NULL)),
    CONSTRAINT ck_db_recovery_target_mode CHECK (recovery_mode IN
                                                 ('RESTORE', 'ROLLBACK_SQL', 'RECORD', 'TABLE', 'FLASHBACK')),
    CONSTRAINT ck_db_recovery_target_status CHECK (status IN ('PENDING', 'RUNNING', 'VERIFYING', 'COMPLETED', 'FAILED',
                                                              'CANCELLED')),
    CONSTRAINT ck_db_recovery_target_sha CHECK (result_sha256 IS NULL OR REGEXP_LIKE(result_sha256, '^[0-9a-fA-F]{64}$', 'c'))
);

CREATE TABLE db_recovery_approval
(
    id                       VARCHAR2(36 CHAR)           NOT NULL,
    recovery_id              VARCHAR2(36 CHAR)           NOT NULL,
    approval_request_id      VARCHAR2(128 CHAR)          NOT NULL,
    approval_status          VARCHAR2(16 CHAR)           NOT NULL,
    requested_by             VARCHAR2(128 CHAR)          NOT NULL,
    submitted_at             TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    decided_at               TIMESTAMP(6) WITH TIME ZONE,
    approved_snapshot_sha256 CHAR(64)                    NOT NULL,
    CONSTRAINT pk_db_recovery_approval PRIMARY KEY (id),
    CONSTRAINT uq_db_recovery_approval_request UNIQUE (approval_request_id),
    CONSTRAINT fk_db_recovery_approval_recovery FOREIGN KEY (recovery_id) REFERENCES db_recovery (id),
    CONSTRAINT ck_db_recovery_approval_status CHECK (approval_status IN ('PENDING', 'APPROVED', 'REJECTED', 'CANCELLED')),
    CONSTRAINT ck_db_recovery_approval_sha CHECK (REGEXP_LIKE(approved_snapshot_sha256, '^[0-9a-fA-F]{64}$', 'c'))
);

CREATE TABLE db_audit_event
(
    id               VARCHAR2(36 CHAR)           NOT NULL,
    event_at         TIMESTAMP(6) WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL,
    actor_type       VARCHAR2(16 CHAR)           NOT NULL,
    actor_id         VARCHAR2(128 CHAR)          NOT NULL,
    event_type       VARCHAR2(64 CHAR)           NOT NULL,
    project_id       VARCHAR2(36 CHAR),
    activity_id      VARCHAR2(36 CHAR),
    execution_id     VARCHAR2(36 CHAR),
    correlation_id   VARCHAR2(128 CHAR),
    previous_status  VARCHAR2(32 CHAR),
    new_status       VARCHAR2(32 CHAR),
    details_redacted VARCHAR2(2000 CHAR),
    CONSTRAINT pk_db_audit_event PRIMARY KEY (id),
    CONSTRAINT fk_db_audit_project FOREIGN KEY (project_id) REFERENCES db_project (id),
    CONSTRAINT fk_db_audit_activity FOREIGN KEY (activity_id) REFERENCES db_activity (id),
    CONSTRAINT fk_db_audit_execution FOREIGN KEY (execution_id) REFERENCES db_execution (id),
    CONSTRAINT ck_db_audit_actor_type CHECK (actor_type IN ('USER', 'WORKER', 'SYSTEM'))
);

-- Indexes equivalent to uq_db_activity_env_order and uq_db_execution_step_order
-- are supplied by their Oracle unique constraints and are not recreated.
CREATE INDEX ix_db_project_member_project_enabled
    ON db_project_member (project_id, enabled);
CREATE INDEX ix_db_project_environment_project_enabled_order
    ON db_project_environment (project_id, enabled, promotion_order);
CREATE INDEX ix_db_project_env_datasource_enabled
    ON db_project_env_datasource (project_environment_id, enabled);
CREATE INDEX ix_db_project_env_datasource_source
    ON db_project_env_datasource (data_source_id);
CREATE INDEX ix_db_activity_project_created
    ON db_activity (project_id, created_at DESC);
CREATE INDEX ix_db_activity_status_updated
    ON db_activity (status, updated_at DESC);
CREATE INDEX ix_db_activity_env_source_order
    ON db_activity_env_source (activity_env_id, execution_order);
CREATE INDEX ix_db_execution_activity_requested
    ON db_execution (activity_id, requested_at DESC);
CREATE INDEX ix_db_execution_status_requested
    ON db_execution (status, requested_at);
CREATE INDEX ix_db_environment_execution_status
    ON db_environment_execution (execution_id, status);
CREATE INDEX ix_db_target_execution_status
    ON db_target_execution (environment_execution_id, status);
CREATE INDEX ix_db_execution_event_target_time
    ON db_execution_event (target_execution_id, event_at);
CREATE INDEX ix_db_backup_target_created
    ON db_backup (target_execution_id, created_at DESC);
CREATE INDEX ix_db_backup_status_expiry
    ON db_backup (status, expires_at);
CREATE INDEX ix_db_recovery_origin_created
    ON db_recovery (originating_execution_id, requested_at DESC);
CREATE INDEX ix_db_recovery_target_recovery
    ON db_recovery_target (recovery_id);
CREATE INDEX ix_db_audit_event_time
    ON db_audit_event (event_at DESC);
CREATE INDEX ix_db_audit_project_time
    ON db_audit_event (project_id, event_at DESC);
CREATE INDEX ix_db_audit_activity_time
    ON db_audit_event (activity_id, event_at DESC);
