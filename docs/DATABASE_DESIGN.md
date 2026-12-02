# Database Design

## 1. Purpose and database boundary

The Database Operations module separates application metadata
persistence from operational database execution.

The service has two distinct database roles:

1. **Metadata database**: Oracle stores projects, project memberships,
   logical data sources, activity definitions, immutable script
   versions, approval references, execution state, backup metadata,
   recovery state, and audit events.
2. **Target databases**: Approved non-production Oracle or PostgreSQL
   databases against which authorized operational scripts may run.

Oracle is the supported application metadata engine.

Oracle and PostgreSQL are supported operational database engines.

Flyway migrations apply exclusively to the metadata database.
Operational databases must never receive Database Operations
metadata migrations.

The legacy PostgreSQL metadata database is retained for migration
verification and recovery.

WSO2 Identity Server and its PostgreSQL persistence are independent
of the Database Operations metadata datasource.

### Metadata account separation

| Account | Responsibility |
|---|---|
| Metadata schema owner | Owns metadata tables, constraints, and indexes |
| Migration identity | Executes approved metadata schema migrations |
| Runtime identity | Performs explicitly granted metadata operations |
| Operational identity | Connects only to approved operational targets |

The verified local Oracle rehearsal uses:

| Property | Value |
|---|---|
| Schema owner | DBOPS_META_RH |
| Migration proxy | DBOPS_MIG_RH |
| Migration connection identity | DBOPS_MIG_RH[DBOPS_META_RH] |
| Runtime identity | DBOPS_APP_RH |
| Oracle service | FREEPDB1 |

The runtime identity must not inherit migration or administrative
privileges.

These account names describe the local rehearsal environment.
Deployment accounts and privileges require environment-specific
approval.

### Operational target isolation

Operational connections must:

- Resolve the exact project, environment, and datasource mapping.
- Match the registered approved JDBC URL and database engine.
- Resolve credentials from the configured Vault secret reference.
- Use a restricted operational account.
- Never fall back to the metadata datasource.
- Never use a database superuser as an execution account.

A successful connection test is not authorization to execute SQL.

### Operational connection lifecycle

Normal application startup establishes mandatory metadata
database connectivity without opening static operational pools.

Operational datasource mappings are persisted independently
of connection pools.

An approved mapping does not imply an open connection or
continuous monitoring of the target.

Operational connectivity is verified on demand using the
authorized project-scoped connection-testing API.

## 2. Design goals

- Normalize configuration and lifecycle records; avoid copying credentials into
  activities or executions.
- Reference a central logical data source while keeping each project's environment
  connection configuration distinct.
- Preserve the exact approved activity, script-package version, target mapping, and
  parameter snapshot used by each execution.
- Track status independently for activity, environment, target data source, script step,
  backup, and recovery.
- Keep large artifacts and execution logs out of relational rows.
- Enforce invariants using foreign keys, unique constraints, check constraints, and
  transactions.
- Support paging and time-bounded queries as records grow.
- Keep approval, identity, notification, and shared audit services as external system of
  record where the Assurance Portal already provides them.

## 3. Entity relationship overview

```mermaid
erDiagram
    DB_PROJECT ||--o{ DB_PROJECT_MEMBER : has
    DB_PROJECT ||--o{ DB_PROJECT_ENVIRONMENT : enables
    DB_ENVIRONMENT ||--o{ DB_PROJECT_ENVIRONMENT : identifies
    DB_PROJECT_ENVIRONMENT ||--o{ DB_PROJECT_ENV_DATASOURCE : configures
    DB_DATA_SOURCE ||--o{ DB_PROJECT_ENV_DATASOURCE : represents

    DB_ACTIVITY_TYPE ||--o{ DB_SUB_ACTIVITY_TYPE : contains
    DB_PROJECT ||--o{ DB_ACTIVITY : owns
    DB_ACTIVITY_TYPE ||--o{ DB_ACTIVITY : classifies
    DB_SUB_ACTIVITY_TYPE ||--o{ DB_ACTIVITY : classifies
    DB_ACTIVITY ||--o{ DB_ACTIVITY_ENV : selects
    DB_PROJECT_ENVIRONMENT ||--o{ DB_ACTIVITY_ENV : targets
    DB_ACTIVITY_ENV ||--o{ DB_ACTIVITY_ENV_SOURCE : selects
    DB_PROJECT_ENV_DATASOURCE ||--o{ DB_ACTIVITY_ENV_SOURCE : references

    DB_SCRIPT_PACKAGE ||--o{ DB_SCRIPT_PACKAGE_VERSION : versions
    DB_SCRIPT_PACKAGE_VERSION ||--o{ DB_SCRIPT : contains
    DB_SCRIPT ||--o{ DB_SCRIPT_PARAMETER : defines
    DB_SCRIPT ||--o{ DB_SCRIPT_DEPENDENCY : depends
    DB_ACTIVITY_ENV_SOURCE ||--o{ DB_ACTIVITY_SCRIPT_PACKAGE_ASSIGNMENT : assigns
    DB_SCRIPT_PACKAGE_VERSION ||--o{ DB_ACTIVITY_SCRIPT_PACKAGE_ASSIGNMENT : pins

    DB_ACTIVITY ||--o{ DB_ACTIVITY_APPROVAL : references
    DB_ACTIVITY ||--o{ DB_EXECUTION : runs
    DB_EXECUTION ||--o{ DB_ENVIRONMENT_EXECUTION : fans_out
    DB_ENVIRONMENT_EXECUTION ||--o{ DB_TARGET_EXECUTION : fans_out
    DB_ACTIVITY_ENV_SOURCE ||--o{ DB_TARGET_EXECUTION : executes
    DB_TARGET_EXECUTION ||--o{ DB_EXECUTION_STEP : records
    DB_SCRIPT ||--o{ DB_EXECUTION_STEP : executes
    DB_EXECUTION_STEP ||--o{ DB_EXECUTION_PARAMETER : snapshots
    DB_TARGET_EXECUTION ||--o{ DB_BACKUP : creates

    DB_EXECUTION ||--o{ DB_RECOVERY : may_require
    DB_RECOVERY ||--o{ DB_RECOVERY_TARGET : targets
    DB_TARGET_EXECUTION ||--o{ DB_RECOVERY_TARGET : recovers
    DB_BACKUP o|--o{ DB_RECOVERY_TARGET : may_restore
    DB_RECOVERY ||--o{ DB_RECOVERY_APPROVAL : references

    DB_PROJECT o|--o{ DB_AUDIT_EVENT : scopes
    DB_ACTIVITY o|--o{ DB_AUDIT_EVENT : scopes
    DB_EXECUTION o|--o{ DB_AUDIT_EVENT : scopes
```

`DB_PROJECT_ENV_DATASOURCE` is the project/environment-specific connection mapping.
It references the reusable logical `DB_DATA_SOURCE` definition, but contains the
environment-specific endpoint and secret reference. That distinction allows `CORE_DB`
to be the same logical source in UAT and STAGE while each environment connects to a
different database host and credential.

## 4. Table catalog

The following is the logical table contract. Physical types must use the dialect mapping
in section 5.

### 4.1 Shared configuration

| Table | Purpose and key columns | Constraints |
|-------|-------------------------|-------------|
| `db_project` | `id`, `project_code`, `project_name`, `owner_name`, `status`, `promotion_mode`, `created_by`, timestamps, `row_version` | PK `id`; unique `project_code`; checked status and promotion mode |
| `db_project_member` | `id`, `project_id`, external `user_id`, `role_code`, `enabled`, `created_at`, `created_by` | FK project; unique `(project_id, user_id)`; roles are project-scoped, not a local identity store |
| `db_environment` | `code`, `name`, `description`, `sort_order`, `is_production`, `enabled` | PK code; seed UAT/STAGE/STAGE2/STAGE3; production targets excluded by policy |
| `db_project_environment` | `id`, `project_id`, `environment_code`, `enabled`, `promotion_order`, optional approval-policy reference, timestamps | FKs project/environment; unique `(project_id, environment_code)`; unique `(project_id, promotion_order)` when order is set |
| `db_data_source` | `id`, `DATA_SOURCE`, `data_source_name`, `engine`, description, enabled, timestamps, `row_version` | PK id; unique logical code; engine check ORACLE/POSTGRESQL |
| `db_project_env_datasource` | `id`, `project_environment_id`, `data_source_id`, `schema_name`, `jdbc_url`, `secret_ref`, `enabled`, timeout/pool policy reference, timestamps, `row_version` | FKs project environment and logical data source; unique `(project_environment_id, data_source_id)`; endpoint engine must match logical source |

`db_data_source` is a logical source definition; it must not contain a single universal
JDBC URL or credential if it is reused across different environments. The endpoint and
secret reference belong to `db_project_env_datasource`. A central secret provider owns
the actual credential values; metadata stores only the reference.

`secret_ref` is a relative path in the configured Vault KV v2 mount, not a credential.
The application reads `username` and `password` from the referenced secret only when
testing or opening the selected environment connection. Never store Vault tokens or
database credentials in these metadata tables.

### 4.2 Catalog and templates

| Table | Purpose and key columns | Constraints |
|-------|-------------------------|-------------|
| `db_activity_type` | `id`, unique `code`, `name`, description, enabled, risk class, timestamps | Stable catalog key; soft-disable instead of deleting used entries |
| `db_sub_activity_type` | `id`, `activity_type_id`, code, name, description, enabled, risk class | FK activity type; unique `(activity_type_id, code)` |
| `db_activity_template` | `id`, code, name, description, activity/subactivity references, enabled, owner, timestamps, `row_version` | Unique code; catalog FKs; templates are mutable only as drafts or versioned if approved |
| `db_activity_template_version` | `id`, template_id, version number, immutable configuration document, checksum, created_by, created_at | FK template; unique `(template_id, version_number)`; immutable after use |

Shared IAM owns users and global roles. Shared Approval Center owns approval policies and
decisions. Database Operations stores external references and operational snapshots,
not parallel copies of these systems of record.

### 4.3 Activity configuration

| Table | Purpose and key columns | Constraints |
|-------|-------------------------|-------------|
| `db_activity` | `id`, human-readable `activity_code`, `project_id`, activity/subactivity references, name, change reference, description, priority, status, execution mode, requested_by, timestamps, `row_version` | Unique activity code; FKs project/catalog; checked state and priority; optimistic concurrency |
| `db_activity_env` | `id`, activity_id, project_environment_id, execution order, status/policy snapshot | FKs activity and project environment; unique `(activity_id, project_environment_id)` |
| `db_activity_env_source` | `id`, activity_env_id, project_env_datasource_id, execution order, status, required flag | FKs activity environment and configured source; unique `(activity_env_id, project_env_datasource_id)` |
| `db_activity_env_source_dependency` | `source_id`, `depends_on_source_id` | Composite PK; both FKs to source selection; reject self-dependency and cycles in service validation |
| `db_activity_script_package` | `id`, package code, name, description, owner, timestamps | Unique package code |
| `db_activity_script_package_version` | `id`, package_id, version, status, checksum, created_by, created_at, validated_at | Unique `(package_id, version)`; immutable once approved or assigned |
| `db_activity_script` | `id`, package_version_id, script_code, name, script_type, SQL content or immutable object reference, content checksum, execution order, transaction mode, timeout, error policy, description | FK package version; unique `(package_version_id, script_code)`; checked script type and policy |
| `db_activity_script_parameter` | `id`, script_id, name, data_type, required, default expression/value, sensitive flag, description | FK script; unique `(script_id, name)`; never store runtime secrets as defaults |
| `db_activity_script_dependency` | `script_id`, `depends_on_script_id` | Composite PK; both FKs to script; reject self-dependency and cycles in validation |
| `db_activity_script_package_assignment` | `id`, activity_env_source_id, package_version_id, assignment_mode, assigned_by, assigned_at | FKs selected source and immutable package version; normally one active assignment per selected source |

The baseline stores bounded SQL script content directly in `TEXT` / `CLOB`, with an
immutable checksum. Enforce a request-size limit in the API (start with 1 MiB per
script), and never mutate a package version after approval. Backup files and execution
logs remain in controlled artifact storage, not in these script rows. Sensitive
execution parameter snapshots must be encrypted by the application; validate the
encryption metadata before insert.

### 4.4 Approval references

| Table | Purpose and key columns | Constraints |
|-------|-------------------------|-------------|
| `db_activity_approval` | `id`, activity_id, external approval request ID, approval status snapshot, requested_by, submitted_at, decided_at, approved activity checksum/config version, correlation ID | FK activity; unique external request ID; append history for resubmission |
| `db_recovery_approval` | `id`, recovery_id, external approval request ID, status snapshot, requested_by, submitted_at, decided_at, approved recovery checksum | FK recovery; unique external request ID |

Approval Center remains the authority for decisions and eligible approvers. These tables
preserve the exact reference and approved snapshot needed for execution/audit. A
requester must not approve their own activity.

### 4.5 Execution and audit

| Table | Purpose and key columns | Constraints |
|-------|-------------------------|-------------|
| `db_execution` | `id`, activity_id, attempt number, idempotency key, request/actor, status, execution mode, approved snapshot checksum, requested/started/ended timestamps, correlation ID | FK activity; unique idempotency key in its scope; new retry gets a new execution record |
| `db_environment_execution` | `id`, execution_id, activity_env_id, status, started/ended timestamps, sequence order | FKs execution and selected environment; unique `(execution_id, activity_env_id)` |
| `db_target_execution` | `id`, environment_execution_id, activity_env_source_id, status, worker/job reference, attempt, precheck outcome, started/ended timestamps, safe result summary | FKs environment execution and selected source; unique target per environment execution/attempt |
| `db_execution_step` | `id`, target_execution_id, script_id, step order, status, started/ended timestamps, duration, rows affected, error code, redacted error summary, result artifact key | FKs target execution/script; unique `(target_execution_id, step_order)` |
| `db_execution_parameter` | `id`, execution_step_id, parameter name/type, encrypted value or non-sensitive value, encryption key reference, checksum | FK step; unique `(execution_step_id, parameter_name)`; never log raw sensitive values |
| `db_execution_event` | `id`, target_execution_id, event type, event timestamp, correlation ID, bounded/redacted details | FK target execution; append-only; time-partition candidate |
| `db_audit_event` | `id`, event timestamp, actor type/id, event type, project/activity/execution references, correlation ID, before/after status, redacted metadata | Append-only; nullable FKs for system-level events; time-partition candidate |

Store large worker logs in controlled log/artifact storage and reference them from
execution records. Do not put unbounded logs, result sets, backup bytes, or raw customer
data in metadata tables.

### 4.6 Backup and recovery

| Table | Purpose and key columns | Constraints |
|-------|-------------------------|-------------|
| `db_backup` | `id`, target_execution_id, project/environment/source references, backup type, status, storage object key, size bytes, record count, SHA-256 checksum, created/verified/expiry timestamps, worker identity | FK target execution; unique object key; positive size; only verified, unexpired backups are restore candidates |
| `db_recovery` | `id`, originating execution_id, recovery code, status, reason, requested_by, validation result/checksum, external approval reference, requested/started/ended timestamps | FK execution; unique recovery code; explicit state transitions |
| `db_recovery_target` | `id`, recovery_id, target_execution_id, backup_id nullable, recovery package version nullable, recovery mode, status, result/checksum | FKs recovery, affected target execution, optional backup/package; require exactly the approved recovery method |

Backup contents live in encrypted, access-controlled NFS/object storage, not in the
metadata database. Metadata stores references, checksums, retention, and verification.
Recovery targets only failed/affected sources unless a DBA-approved recovery plan says
otherwise. Failure must not automatically trigger rollback.

## 5. Physical types for PostgreSQL and Oracle

The metadata model maintains compatible logical structures through
separate dialect-specific Flyway migrations.

Oracle is the active application metadata engine.
The PostgreSQL migration chain is retained for legacy compatibility,
migration rehearsal, and relevant integration test configurations.

### Physical type mapping

| Logical type | Legacy PostgreSQL | Oracle metadata |
|---|---|---|
| Internal ID | VARCHAR(36) | VARCHAR2(36 CHAR) |
| Human-readable code | VARCHAR(n) | VARCHAR2(n CHAR) |
| Boolean | BOOLEAN | BOOLEAN |
| Timestamp with time zone | TIMESTAMPTZ | TIMESTAMP(6) WITH TIME ZONE |
| Large SQL or text | TEXT | CLOB |
| Large integer | BIGINT | NUMBER(19,0) |
| Integer | INTEGER | NUMBER(10,0) |
| Small integer | SMALLINT | NUMBER(5,0) |
| Configuration document | TEXT | CLOB |

The Oracle metadata schema uses native Boolean support provided
by the verified Oracle 26ai environment.

Internal identifiers retain their existing string UUID representation.
Migration must preserve all existing identifiers and references.

Oracle numeric constraints preserve applicable PostgreSQL integer
ranges.

Oracle treats empty character strings as NULL. Migration validation
must explicitly account for this behavior.

Timestamp reconciliation must preserve instants at the supported
database precision.

Oracle conditional unique indexes reproduce applicable PostgreSQL
nullable uniqueness behavior where required.

The application must not assume that identical logical schemas
imply identical SQL syntax or database behavior.

### Flyway migration locations

Oracle metadata:

    src/main/resources/db/migration-oracle/

Legacy PostgreSQL:

    src/main/resources/db/migration/

Each migration chain contains V1 through V4.

Select exactly one migration location for the intended metadata
engine.

Never combine dialect-specific migration locations against one
database.

Normal application startup keeps Flyway disabled. Migration execution
requires the dedicated migration identity and an approved procedure.

### Verified local structural reconciliation

| Structure | Verified count |
|---|---:|
| Metadata tables | 32 |
| Metadata columns | 284 |
| Primary keys | 32 |
| Unique constraints | 40 |
| Foreign keys | 46 |
| Named check constraints | 67 |
| Explicit indexes | 21 |
| Native Oracle Boolean columns | 13 |
| Oracle CLOB columns | 3 |
| Oracle timestamp-with-time-zone columns | 49 |
| Invalid or disabled constraints | 0 |

These counts represent the completed local Oracle migration
rehearsal, not universal compatibility certification.

## 6. Status and concurrency rules

Persist statuses as constrained strings or small reference codes, not database-specific
native enums. Validate transitions in the service layer and enforce valid values in
database check constraints.

Required independent state groups:

- Activity: `DRAFT`, `SUBMITTED`, `PENDING_APPROVAL`, `APPROVED`, `REJECTED`,
  `IN_PROGRESS`, `COMPLETED`, `PARTIALLY_COMPLETED`, `FAILED`, `CANCELLED`
- Environment execution: `PENDING`, `READY`, `BLOCKED`, `RUNNING`, `COMPLETED`,
  `FAILED`, `SKIPPED`
- Target execution: `PENDING`, `PRECHECK_RUNNING`, `PRECHECK_FAILED`, `BACKUP_RUNNING`,
  `BACKUP_COMPLETED`, `EXECUTING`, `VERIFYING`, `COMPLETED`, `FAILED`,
  `CANCEL_REQUESTED`, `CANCELLED`
- Script step: `PENDING`, `RUNNING`, `SUCCESS`, `FAILED`, `SKIPPED`
- Backup: `PENDING`, `RUNNING`, `COMPLETED`, `VERIFIED`, `FAILED`, `EXPIRED`
- Recovery: `DRAFT`, `PENDING_APPROVAL`, `APPROVED`, `RUNNING`, `VERIFYING`,
  `COMPLETED`, `FAILED`, `CANCELLED`

Use `row_version` optimistic locking on mutable aggregate roots such as project,
data-source configuration, activity, and script-package draft. Execution, audit, and
approval history are append-oriented; use explicit state-transition updates rather than
uncoordinated read/modify/write.

Queue claiming must be atomic, using a state transition/update with a condition or
database-specific `SKIP LOCKED` strategy. Do not hold a metadata transaction open during
long-running target SQL.

## 7. Indexing and growth strategy

### Baseline indexes

Create indexes for all foreign-key columns used in joins or deletes. At minimum:

- `db_project_member(project_id, enabled)`
- `db_project_environment(project_id, enabled, promotion_order)`
- `db_project_env_datasource(project_environment_id, enabled)`
- `db_project_env_datasource(data_source_id)`
- `db_activity(project_id, created_at DESC)`
- `db_activity(status, updated_at DESC)`
- `db_activity_env(activity_id, execution_order)`
- `db_activity_env_source(activity_env_id, execution_order)`
- `db_activity_script_package_assignment(activity_env_source_id)`
- `db_execution(activity_id, requested_at DESC)`
- `db_execution(status, requested_at)`
- `db_environment_execution(execution_id, status)`
- `db_target_execution(environment_execution_id, status)`
- `db_execution_step(target_execution_id, step_order)`
- `db_backup(target_execution_id, created_at DESC)`
- `db_backup(status, expires_at)`
- `db_recovery(originating_execution_id, created_at DESC)`

Use unique constraints to enforce identity and prevent duplicate assignment. Avoid
indexes on low-cardinality flags alone unless workload measurements show benefit.
Every additional index increases write cost and storage; validate query plans on
representative data.

### Partitioning and retention

Do not partition small configuration tables prematurely. As append-only execution and
audit history grows:

- Consider time-range partitioning for `db_audit_event`, `db_execution_event`, and
  possibly `db_execution_step`, based on observed volume and retention requirements.
- Use monthly partitions as a starting candidate, not a fixed mandate.
- Keep partition keys aligned with the most common time-filtered queries.
- Define retention/archive policy before deleting operational history.
- Maintain global identity and idempotency constraints carefully; some databases impose
  partition-key requirements on unique indexes.
- Keep backups in artifact storage with lifecycle expiration; never partition binary
  backup data into the metadata database.

Introduce partitioning only after load tests or production metrics show a need. Correct
indexes, bounded queries, pagination, and log/artifact separation deliver more value
early.

### Query practices

- Require pagination for list endpoints that can grow without bound.
- Use keyset pagination for large histories; offset pagination is acceptable for small
  catalogs and shallow pages.
- Select only response columns needed; avoid loading script content in activity lists.
- Fetch execution history by activity/source and a time window.
- Use bounded batches for cleanup and archival jobs.
- Do not use database-wide `COUNT(*)` for every dashboard refresh at high volume;
  introduce pre-aggregated summaries only after measuring query impact.

## 8. Migration compatibility

The metadata model uses db_data_source as the reusable logical
datasource catalog.

db_project_env_datasource references the logical datasource through
data_source_id and retains environment-specific connection settings:

- JDBC URL.
- Schema name.
- Vault secret reference.
- Enabled state.
- Connection and validation timeouts.

Credentials must not be persisted in these mapping records.

### Versioned migration history

| Version | Responsibility |
|---|---|
| V1 | Metadata schema and initial environment records |
| V2 | Add user-scoped project membership index |
| V3 | Optimize project membership indexing |
| V4 | Remove redundant project membership index |

Both dialect-specific migration chains must retain their applied
migration history.

Do not edit already-applied migrations.

Future schema changes require new versioned migrations and
appropriate compatibility verification.

### PostgreSQL-to-Oracle metadata migration

The local migration rehearsal verified:

- Consistent PostgreSQL source snapshot.
- Oracle metadata structure compatibility.
- Dependency-ordered transactional data transfer.
- Existing identifier preservation.
- Project membership preservation.
- Environment and datasource mapping preservation.
- Vault secret reference preservation.
- Rollback-only migration rehearsal.
- Permanent migration commit.
- Independent post-commit reconciliation.

The migration reconciled 31 records across 32 metadata tables.

The original PostgreSQL source remains preserved for recovery.

### Post-migration operational configuration changes

The WING_PAYMENT / STAGE3 / PAYMENT_DB mapping was deliberately
changed after successful metadata reconciliation.

Previous JDBC URL:

    jdbc:postgresql://127.0.0.1:5433/dbops

Updated JDBC URL:

    jdbc:postgresql://127.0.0.1:5433/payment_db

This separates the operational PostgreSQL target from the legacy
metadata database.

The change updates the target JDBC URL, updated timestamp, and
row version while preserving the existing mapping identifier and
Vault secret reference.

The original migration snapshot represents the state before this
approved local configuration change.

Do not rerun the original exact-row reconciliation expecting the
post-cutover Oracle data to remain identical to the PostgreSQL
source.

### Logical datasource identity

Datasource codes are reusable logical identifiers.

Do not make datasource identity unique by environment unless the
domain explicitly requires independent logical datasource records.

## 9. Table creation ownership

| Database | Table creation policy |
|---|---|
| Oracle metadata | Versioned metadata Flyway migrations only |
| Legacy PostgreSQL metadata | Preserve existing migration history and recovery data |
| Oracle operational target | Approved operational SQL only |
| PostgreSQL operational target | Approved operational SQL only |
| WSO2 PostgreSQL | Managed independently by IAM infrastructure |

The worker must resolve its operational target using the exact
project, environment, and datasource mapping.

Metadata migrations must never run against registered operational
targets.

### Verified local PostgreSQL isolation

| Property | Value |
|---|---|
| Container | postgres |
| Published port | 5433 |
| Legacy metadata database | dbops |
| Operational database | payment_db |
| Database owner | payment_owner |
| Operational login | payment_app |
| Authentication | SCRAM-SHA-256 |
| Connection limit | 5 |

The payment_owner account has NOLOGIN.

The payment_app account is not a superuser and has no database
creation, role creation, replication, or BYPASSRLS privileges
by the intended provisioning configuration.

Role-specific PostgreSQL authentication rules restrict payment_app
to payment_db and require password authentication.

Positive and negative authentication tests verified:

- Successful authentication using the correct password.
- Rejection of an incorrect password.
- Rejection of access to the legacy dbops database.
- Rejection of access to postgres and template1.
- Rejection of local connections without a password.

Existing trust authentication rules for other accounts require
separate hardening.

The PAYMENT schema and operational DDL/DML privileges require
separate execution-stage verification.

Local database isolation does not replace production infrastructure
and network isolation requirements.

## 10. Architecture decisions and outstanding approvals

### Implemented and locally verified

- Oracle application metadata persistence.
- Separate Oracle and legacy PostgreSQL migration chains.
- Dedicated migration and runtime database identities.
- Metadata and operational datasource separation.
- Project-level authorization and membership preservation.
- Approved operational target validation.
- Vault-based operational credential resolution.
- Local backup and restore rehearsal.
- PostgreSQL operational database isolation.
- Seven successful operational datasource connections.

### Outstanding decisions and qualification

- Formal Portal and DBA architecture approval.
- Production metadata migration deployment procedure.
- Reproducible secure database provisioning for fresh installations.
- Operational schema ownership and execution privileges.
- Database-specific SQL execution and recovery policies.
- Approval, audit, and identity correlation contracts.
- Backup artifact retention and encryption policies.
- Historical Vault secret retention and privileged credential rotation.
- Hardening of remaining PostgreSQL trust authentication rules.
- Production availability, capacity, and disaster recovery qualification.

Local verification must not be interpreted as production approval.

## 11. Schema initialization and migration execution

The versioned Flyway migrations are the authoritative metadata
schema initialization mechanism.

### Oracle metadata migrations

    src/main/resources/db/migration-oracle/V1__database_operations_schema.sql
    src/main/resources/db/migration-oracle/V2__add_idx_user_scoped_project_listig.sql
    src/main/resources/db/migration-oracle/V3__optimize_project_member_index.sql
    src/main/resources/db/migration-oracle/V4__remove_redundant_project_member_index.sql

### Legacy PostgreSQL migrations

    src/main/resources/db/migration/V1__database_operations_schema.sql
    src/main/resources/db/migration/V2__add_idx_user_scoped_project_listig.sql
    src/main/resources/db/migration/V3__optimize_project_member_index.sql
    src/main/resources/db/migration/V4__remove_redundant_project_member_index.sql

The Oracle migration location must be selected explicitly:

    METADATA_MIGRATION_LOCATIONS=classpath:db/migration-oracle

Normal runtime configuration:

    METADATA_MIGRATION_ENABLED=false

Migration credentials must remain separate from runtime credentials.

Schema creation and migration execution must use an approved
migration identity and deployment procedure.

Never execute fresh-install baseline SQL directly against an
already initialized metadata database.

Never execute metadata migrations against operational databases.

Do not configure Flyway clean, automatic baseline, or automatic
schema creation as substitutes for controlled provisioning.

The production migration execution procedure must be independently
reviewed and qualified before deployment.
