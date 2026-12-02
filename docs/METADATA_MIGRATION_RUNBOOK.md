# Metadata Migration and Recovery Runbook

## 1. Purpose

This runbook documents the controlled PostgreSQL-to-Oracle
metadata migration process for Assurance Database Operations.

Oracle is the supported application metadata engine.

Oracle and PostgreSQL remain supported operational
database engines.

This procedure describes the completed local migration
rehearsal. Production execution requires separate
DBA, Portal, and security approval.

## 2. Migration boundaries

The migration must preserve:

- Project identifiers.
- Project memberships and roles.
- Logical datasource identifiers.
- Environment mappings.
- Datasource mapping identifiers.
- Vault secret references.
- Existing timestamps and configuration values.
- Applicable relational integrity constraints.

The migration must not modify:

- Operational database structures.
- WSO2 database structures.
- Existing IAM identities.
- Original PostgreSQL metadata records.
- Operational credentials during metadata data transfer.

Operational configuration changes after reconciliation
must be separately documented and approved.

## 3. Verified local environment

| Component | Configuration |
|---|---|
| Source engine | PostgreSQL 17.12 |
| Source host | 127.0.0.1 |
| Source port | 5433 |
| Source database | dbops |
| Destination engine | Oracle AI Database 26ai Free |
| Destination host | 127.0.0.1 |
| Destination port | 1523 |
| Destination service | FREEPDB1 |
| Metadata schema | DBOPS_META_RH |
| Migration proxy | DBOPS_MIG_RH |
| Runtime account | DBOPS_APP_RH |
| Java toolchain | Java 25 |
| Application profile | dev |

These settings describe the local rehearsal only.

## 4. Preconditions

Before beginning a new migration:

- Obtain approval for the source and destination.
- Identify the migration operator and responsible DBA.
- Record the application version and Git commit.
- Establish the source write-freeze boundary.
- Verify source and destination connectivity.
- Provision separate migration and runtime accounts.
- Verify available storage and backup capacity.
- Confirm the destination is in the expected initial state.
- Confirm the rollback and recovery procedure.
- Ensure no operational SQL execution is in progress.

Do not proceed if any mandatory precondition fails.

## 5. Metadata schema preparation

Oracle migration location:

    classpath:db/migration-oracle

Legacy PostgreSQL migration location:

    classpath:db/migration

Both migration chains contain V1 through V4.

Use only the migration location corresponding to the
selected database engine.

Never execute metadata migrations against operational
database targets.

### Migration configuration

    METADATA_MIGRATION_ENABLED=false
    METADATA_MIGRATION_LOCATIONS=classpath:db/migration-oracle

The supplemental metadata-migration profile provides
separate migration credentials.

Schema preparation must use the approved migration
identity, not the runtime account.

The production migration execution mechanism remains
subject to separate qualification.

### Local structural acceptance baseline

| Structure | Expected rehearsal count |
|---|---:|
| Tables | 32 |
| Columns | 284 |
| Primary keys | 32 |
| Unique constraints | 40 |
| Foreign keys | 46 |
| Named check constraints | 67 |
| Explicit indexes | 21 |
| Boolean columns | 13 |
| CLOB columns | 3 |
| Timestamp-with-time-zone columns | 49 |

These counts apply to the rehearsed V1-V4 schema.
Future schema versions require a new approved baseline.

## 6. Backup and restore preparation

### PostgreSQL

Create a consistent logical backup using pg_dump.

Use custom archive format and verify that pg_restore
can read the archive.

Record:

- Source database identity.
- Backup creation timestamp.
- Backup size.
- SHA-256 checksum.
- Backup storage location.
- Restore verification result.

Restore the backup into an isolated temporary database.

Reconcile metadata records and Flyway history.

Do not restore over the active source database.

### Oracle

Use approved Oracle Data Pump tooling.

The completed local rehearsal used DBMS_DATAPUMP
through the dedicated migration identity.

Use a dedicated temporary directory object with
restricted permissions.

Record the export job result and backup SHA-256.

Import into an isolated temporary restore schema.

Verify restored tables, columns, constraints, indexes,
seed records, and Flyway history.

Remove temporary restore resources and directory grants
after successful verification.

Do not overwrite the active metadata schema.

### Backup storage

Store backup artifacts outside the Git repository.

The local rehearsal used:

    %LOCALAPPDATA%\DBOPS\backups

Production backup storage requires approved encryption,
retention, access control, and integrity verification.

Never commit database dumps or backup credentials.

## 7. Migration utility

Source:

    src/integrationTest/java/com/company/assurance/dbops/migration/MetadataMigrationRehearsal.java

The utility must remain outside the production
application artifact.

Dedicated Gradle tasks:

| Task | Responsibility |
|---|---|
| metadataMigrationDryRun | Transactional migration rehearsal |
| metadataMigrationCommit | Guarded permanent data transfer |
| metadataMigrationVerify | Independent post-commit reconciliation |

The utility must not execute automatically as part
of normal application startup or regression tests.

Required sensitive configuration:

    DBOPS_REHEARSAL_SOURCE_PASSWORD
    DBOPS_REHEARSAL_MIGRATION_PASSWORD

Required commit approval:

    DBOPS_REHEARSAL_APPROVED_SNAPSHOT_SHA256

Inject passwords through protected prompts or an
approved secret-management mechanism.

Never place actual passwords in source code, Gradle
configuration, shell history, or documentation.

Verify the utility configuration and destination
state before executing any migration task.

## 8. Rollback-only migration rehearsal

For a new, correctly initialized destination:

    .\gradlew.bat metadataMigrationDryRun `
        --no-configuration-cache

The dry-run must:

1. Establish a consistent read-only source snapshot.
2. Validate the expected destination state.
3. Validate seed records and supported table structures.
4. Transfer records in dependency order.
5. Reconcile source and destination values.
6. Produce a source snapshot fingerprint.
7. Roll back destination data changes.
8. Verify the original destination state is preserved.

The rehearsed destination initially contained
four environment seed records.

The migration transferred 27 additional records
and reconciled all 31 source records.

Do not proceed to commit if any dry-run check fails.

## 9. Permanent migration

After successful dry-run verification, backup restore
verification, and explicit snapshot approval:

    .\gradlew.bat metadataMigrationCommit `
        --no-configuration-cache

The commit operation must:

- Revalidate the approved source fingerprint.
- Validate the expected destination state.
- Preserve all original identifiers.
- Transfer records transactionally.
- Reconcile the transferred records.
- Commit only when all acceptance checks pass.

Do not automatically retry an uncertain commit result.

Inspect the destination state before deciding
whether any further action is required.

Never rerun the commit against an already populated
migration destination.

## 10. Independent reconciliation

Immediately after the migration commit and before
intentional post-migration configuration changes:

    .\gradlew.bat metadataMigrationVerify `
        --no-configuration-cache

Verify complete record reconciliation.

### Completed local migration evidence

| Table | Records |
|---|---:|
| db_project | 3 |
| db_project_member | 7 |
| db_environment | 4 |
| db_project_environment | 7 |
| db_data_source | 3 |
| db_project_env_datasource | 7 |
| Remaining 26 metadata tables | 0 |
| Total | 31 |

The original local migration reconciliation passed.

The PostgreSQL source remained unchanged at the
time of post-commit reconciliation.

Future migrations must use their own approved
source fingerprints and record counts.

## 11. Application cutover

Keep the application stopped during the configuration
switch.

Configure the Oracle runtime datasource:

    METADATA_JDBC_URL=jdbc:oracle:thin:@//127.0.0.1:1523/freepdb1
    METADATA_DB_SCHEMA=DBOPS_META_RH
    METADATA_DB_USERNAME=DBOPS_APP_RH
    METADATA_MIGRATION_ENABLED=false

Supply the runtime password securely.

Do not use the migration identity as the runtime account.

Start the application:

    .\scripts\run-local.ps1 -DeploymentProfile dev

Verify health:

    Invoke-RestMethod `
        -Uri "http://127.0.0.1:8081/actuator/health"

Verify metadata access, project listings, environment
mappings, datasource mappings, and memberships.

Verify HTTP 401 and HTTP 403 behavior.

Use an explicitly authorized account when testing
project-scoped API operations.

Restore temporary local authentication configuration
after testing.

### Metadata-only startup verification

Expected startup report:

    ORACLE [UP] METADATA
    Total: 1 | Connected: 1 | Unavailable: 0
    Operational targets: ON_DEMAND

Verify all three management health endpoints:

    GET /actuator/health
    GET /actuator/health/liveness
    GET /actuator/health/readiness

Liveness checks application lifecycle state.
Readiness includes the mandatory metadata datasource.

Operational target connectivity is verified independently
through authorized project-scoped connection-test requests.

Do not rerun the historical migration utility against the
populated and subsequently updated Oracle destination.

## 12. Operational PostgreSQL isolation

The original PAYMENT_DB operational mapping pointed
to the legacy PostgreSQL metadata database.

The local operational target was separated as follows:

| Property | Configuration |
|---|---|
| Project | WING_PAYMENT |
| Environment | STAGE3 |
| Datasource | PAYMENT_DB |
| Database | payment_db |
| Database owner | payment_owner |
| Operational login | payment_app |
| Authentication | SCRAM-SHA-256 |
| Connection limit | 5 |

The database owner has NOLOGIN.

The operational account must not have superuser,
database creation, role creation, replication,
or BYPASSRLS privileges.

The legacy dbops database remains preserved.

### Authentication policy

The following role-specific rules precede the
existing PostgreSQL authentication rules:

    local payment_db payment_app     scram-sha-256
    local all        payment_app     reject
    host  payment_db payment_app all scram-sha-256
    host  all        payment_app all reject

Back up pg_hba.conf before modification.

Validate pg_hba_file_rules for configuration errors.

Reload PostgreSQL configuration and verify actual
authentication behavior.

### Required security tests

- Correct password authentication succeeds.
- Incorrect password authentication fails.
- Legacy dbops connection is rejected.
- postgres database connection is rejected.
- template1 connection is rejected.
- Local connection without a password is rejected.

All six local authentication tests passed.

Existing trust authentication rules for other
identities remain a security concern.

These rules restrict payment_app but do not provide
complete cluster-wide or infrastructure isolation.

Fresh-install provisioning and remaining authentication
hardening require separate qualification.

## 13. Operational credential and JDBC cutover

Stop the application before changing the credential
and target configuration.

Vault secret reference:

    projects/WING_PAYMENT/environments/STAGE3/data-sources/PAYMENT_DB

Store the restricted payment_app credential in Vault.

Preserve the existing secret reference.

Use KV v2 check-and-set protection and verify
the new secret version.

Update the approved JDBC URL:

    STAGE3_PAYMENT_DB_JDBC_URL=jdbc:postgresql://127.0.0.1:5433/payment_db

Update only the corresponding Oracle metadata mapping
using an approved administrative identity.

Guard the update with:

- Existing mapping identifier.
- Expected previous JDBC URL.
- Expected row version.
- Expected Vault secret reference.
- Exactly one affected record.

Verify the changed mapping before commit.

Keep all unrelated mappings unchanged.

Restart the application only after both credential
and JDBC configuration changes are complete.

### Completed local cutover

The Vault credential advanced from version 2 to 3.

The operational JDBC URL changed from:

    jdbc:postgresql://127.0.0.1:5433/dbops

To:

    jdbc:postgresql://127.0.0.1:5433/payment_db

The Oracle mapping change was committed.

This intentional post-migration change invalidates
exact equality with the original source snapshot.

Do not rerun original snapshot reconciliation
expecting identical records after this cutover.

## 14. Operational connectivity acceptance

Use the authorized application API to discover
projects and their datasource mappings.

For each mapping, invoke:

    POST /api/v1/projects/{projectId}/data-sources/{projectDataSourceId}/test-connection

Verify both API success and connected=true.

Check that there are no missing, unexpected,
or duplicate mappings.

### Completed local report

    Expected    : 7
    Tested      : 7
    Connected   : 7
    Unavailable : 0

Connection testing does not establish operational
schema readiness or SQL execution privileges.

The PAYMENT schema and future DDL/DML privileges
remain separate implementation requirements.

## 15. Failure handling

| Failure | Required action |
|---|---|
| Source fingerprint mismatch | Stop; obtain new approval |
| Destination state mismatch | Stop; inspect destination |
| Schema validation failure | Resolve schema incompatibility |
| Backup verification failure | Recreate and verify backup |
| Dry-run reconciliation failure | Roll back and investigate |
| Uncertain commit outcome | Reconcile destination before retry |
| Runtime connection failure | Keep application unavailable until resolved |
| Authorization failure | Verify identity, membership, and permissions |
| Operational target rejection | Verify exact approved target configuration |
| Vault credential failure | Verify secret version and restricted account |
| Operational isolation failure | Disable operational access and investigate |

Never bypass authorization, target approval,
or database privilege restrictions to obtain
a successful connection report.

## 16. Recovery and rollback boundaries

Before migration commit, roll back the destination
data transaction on validation failure.

After commit, recovery requires explicit inspection
of the destination and original source state.

Do not assume that switching back to PostgreSQL
is safe after Oracle has accepted application writes.

The recovery owner must determine:

- Whether new writes occurred after cutover.
- Whether those writes must be preserved.
- Whether the original source remains consistent.
- Whether a forward repair is preferable.
- Whether an isolated restore is necessary.

The original PostgreSQL database is preserved
as a local recovery source.

Returning to PostgreSQL as the active metadata
engine requires separate compatibility verification
and an approved application recovery procedure.

Never restore privileged superuser credentials as
an operational connectivity workaround.

The completed local logical restore rehearsal
does not establish production RTO, RPO, failover,
failback, or infrastructure disaster recovery.

## 17. Regression and artifact verification

Run the standard regression suite:

    .\gradlew.bat clean check integrationTest `
        --no-configuration-cache --no-daemon

Build the production application artifact:

    .\gradlew.bat bootJar

Inspect the artifact to confirm that
MetadataMigrationRehearsal is excluded.

Run Docker-dependent integration tests separately
against approved disposable test infrastructure.

Review repository changes:

    git status --short --branch
    git diff --check
    git diff --stat

Inspect staged and unstaged changes before commit.

Do not include environment secrets, database dumps,
private keys, access tokens, or sensitive logs.

## 18. Acceptance and outstanding requirements

### Completed local rehearsal

- Oracle V1-V4 schema preparation.
- Metadata structure reconciliation.
- PostgreSQL and Oracle logical backups.
- Isolated backup restore rehearsals.
- Rollback-only migration.
- Guarded permanent migration.
- Independent record reconciliation.
- Runtime metadata access.
- Project-level authorization.
- PostgreSQL operational account isolation.
- Vault operational credential cutover.
- Operational connectivity across seven mappings.

### Pending qualification

- Repository security review and commit.
- Confirmation of temporary local identity restoration.
- Historical Vault secret retention review.
- Privileged credential rotation.
- Remaining PostgreSQL trust authentication hardening.
- Reproducible fresh-install account provisioning.
- Operational schema and execution privileges.
- Enterprise IAM membership verification.
- Formal Portal and DBA approval.
- Production migration execution procedure.
- Production disaster recovery qualification.

## 19. Sign-off record

| Responsibility | Status |
|---|---|
| Backend implementation | Regression passed; final review pending |
| Portal contract owner | Pending |
| Database administrator | Pending |
| Security reviewer | Pending |
| Production deployment approval | Pending |

A successful local migration does not constitute
production deployment approval.

## 20. Related documentation

- [README](../README.md)
- [Database Design](DATABASE_DESIGN.md)
- [Developer Guide](DEVELOPMENT_GUIDE.md)
- [Technology Decisions](TECHNOLOGY_DECISIONS.md)
- [Step 02 Acceptance Record](STEP_02_PORTAL_AND_METADATA.md)

## Final regression and artifact evidence

Verification date: 2026-12-01

| Verification | Result |
|---|---|
| Gradle regression build | PASS |
| Build duration | 2m 35s |
| Build exit code | 0 |
| Spotless formatting | PASS |
| Standard integration tests | PASS |
| Production JAR packaging | PASS |
| Migration utility classes in JAR | 0 |
| Oracle migration files | 4 |
| PostgreSQL migration files | 4 |
| Sensitive filename candidates in JAR | 0 |
| Actual .env ignored and untracked | PASS |

Application artifact:

    assurance-database-operations-0.0.1-SNAPSHOT.jar

The migration utility is excluded from the production artifact.

Docker-specific integration testing, comprehensive secret scanning,
formal Portal and DBA acceptance, and production deployment
qualification remain pending.
