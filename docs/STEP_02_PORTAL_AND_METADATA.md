# Step 02 · Portal contracts and Oracle metadata

**Status:** Local Oracle metadata migration and operational connectivity verified. Formal Portal and DBA acceptance and production deployment qualification remain pending.

## Ownership and trust boundaries

```mermaid
flowchart TD
    B["Portal BFF"] -->|"API access token"| A["Database Operations API"]
    A -->|"Resolve stable project ID"| P["Project Management"]
    A -->|"Resolve stable user ID and eligibility"| I["Identity and Access"]
    A -->|"Project permissions and target mappings"| M["Oracle metadata runtime account"]
    F["Flyway migration account"] -->|"Schema changes"| S["Dedicated metadata schema"]
    M -->|"Scoped data access"| S
```

| Boundary | Proposed contract | Acceptance evidence |
|---|---|---|
| Projects | Project Management owns project identity and lifecycle. Preserve the existing public project IDs and routes during transition. Map an external project ID explicitly where IDs differ. Portal owner confirms which service accepts create and update commands. | Named owner, API specification version, ID mapping and behavior on project disablement |
| Membership | DB Operations enforces module roles per project. Identity and Access supplies a stable user identifier and eligibility. Confirm the system of record for membership assignments. Preserve existing grants only after identity reconciliation. | Mapping of legacy user IDs and one allowed and denied membership fixture |
| Authentication | BFF sends an API access token. Establish tenant, audience, delegated scope and mapping to the stable directory user. WSO2 supplies local POC identities. | Redacted claim contract and approved scope |
| Approval | Proposed submission includes request ID, activity revision, snapshot digest and correlation ID. Decision includes request ID, decision ID, revision, digest, checker identity, outcome and timestamp. Authenticate callbacks and reject stale revisions. | Approval Center owner supplies versioned endpoint, callback authentication and retry contract |
| Audit, notification and reporting | Propose an event envelope with event ID, type, schema version, UTC occurrence time, project ID, aggregate ID, revision and correlation ID. Publish committed transitions from an outbox. Consumers deduplicate by event ID. | Each owner confirms delivery mechanism, authorization, retention and redaction |

Existing project configuration routes include POST /api/v1/projects, POST /api/v1/projects/{projectId}/environments and POST /api/v1/projects/{projectId}/data-sources. Preserve caller behavior until contract owners approve changes.

## Implementation decisions

Oracle is the supported application metadata engine.

Oracle and PostgreSQL remain supported operational
database engines.

The application separates metadata persistence, schema
migration, operational credentials, and target execution.

Environment identifiers remain independent of the
database engine.

Existing project identifiers, datasource identifiers,
memberships, environment mappings, and Vault secret
references are preserved during metadata migration.

WSO2 Identity Server and its PostgreSQL persistence
remain independently managed.

Metadata Flyway migrations must never execute against
operational target databases.

## Local rehearsal environment

| Component | Configuration |
|---|---|
| Java toolchain | Java 25 |
| Spring Boot | 4.1.2 |
| Oracle database | Oracle AI Database 26ai Free |
| Oracle service | FREEPDB1 |
| Oracle published port | 1523 |
| PostgreSQL database | PostgreSQL 17.12 |
| PostgreSQL published port | 5433 |
| Original metadata database | dbops |
| Oracle metadata schema | DBOPS_META_RH |
| Oracle migration proxy | DBOPS_MIG_RH |
| Oracle runtime account | DBOPS_APP_RH |
| Vault mount | kv |
| Deployment profile | dev |

These values describe the local rehearsal environment.
They are not mandatory production account or service names.

## Metadata account separation

| Account | Responsibility |
|---|---|
| DBOPS_META_RH | Metadata schema ownership |
| DBOPS_MIG_RH | Controlled migration proxy authentication |
| DBOPS_APP_RH | Restricted application metadata access |

The migration proxy connects using:

    DBOPS_MIG_RH[DBOPS_META_RH]

The application runtime account has explicit grants for
implemented metadata operations.

The runtime account must not receive schema ownership,
database administration, or migration privileges.

### Verified runtime grants

| Table | Granted privileges |
|---|---|
| db_project | SELECT, INSERT, UPDATE |
| db_project_member | SELECT, INSERT, UPDATE |
| db_environment | SELECT |
| db_project_environment | SELECT, INSERT |
| db_data_source | SELECT, INSERT |
| db_project_env_datasource | SELECT, INSERT |

The local rehearsal established 13 direct object grants
across six tables.

Additional runtime privileges require review when future
features introduce new persistence operations.

Do not grant unrestricted privileges in anticipation of
future requirements.

## Metadata migration configuration

Oracle migration location:

    classpath:db/migration-oracle

Legacy PostgreSQL migration location:

    classpath:db/migration

Both migration chains contain V1 through V4.

Normal application startup uses:

    METADATA_MIGRATION_ENABLED=false

The supplemental metadata-migration profile defines
separate migration credentials and migration locations.

The production migration execution procedure requires
independent qualification and approval.

## Migration rehearsal results

### Structural reconciliation

| Structure | Verified count |
|---|---:|
| Metadata tables | 32 |
| Metadata columns | 284 |
| Primary keys | 32 |
| Unique constraints | 40 |
| Foreign keys | 46 |
| Named check constraints | 67 |
| Explicit indexes | 21 |
| Oracle Boolean columns | 13 |
| Oracle CLOB columns | 3 |
| Timestamp-with-time-zone columns | 49 |
| Disabled or unvalidated constraints | 0 |

The Oracle schema preserves the logical structure and
applicable integrity constraints of the legacy
PostgreSQL metadata schema.

Structural reconciliation does not constitute exhaustive
equivalence testing of every default expression or
database-specific behavior.

### Data reconciliation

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

The migration preserved existing identifiers, memberships,
relationships, timestamps, configuration values, and
Vault secret references for the approved source snapshot.

Four existing destination environment seed records were
reconciled rather than inserted again.

The remaining 27 records were inserted transactionally.

### Migration workflow

| Operation | Local result |
|---|---|
| Consistent PostgreSQL source inventory | PASS |
| Oracle schema provisioning | PASS |
| Dialect-specific Flyway V1-V4 | PASS |
| Column compatibility | PASS |
| Seed reconciliation | PASS |
| PostgreSQL backup | PASS |
| Oracle backup | PASS |
| Rollback-only migration rehearsal | PASS |
| Guarded migration commit | PASS |
| Independent post-commit reconciliation | PASS |
| Source snapshot preservation at reconciliation | PASS |

The approved original source snapshot SHA-256 was:

    936211900be69826928bbd4a6cebca9c5b7270ea7fcd06d76d5366ee7367ee72

The fingerprint identifies the migration rehearsal input.
It is not an authentication credential.

The original PostgreSQL database remains preserved for
recovery.

## Migration utility

The MetadataMigrationRehearsal utility provides an
explicit, controlled Java JDBC migration workflow.

Source location:

    src/integrationTest/java/com/company/assurance/dbops/migration/MetadataMigrationRehearsal.java

Gradle tasks:

| Task | Purpose |
|---|---|
| metadataMigrationDryRun | Validate and roll back destination changes |
| metadataMigrationCommit | Commit an explicitly approved source snapshot |
| metadataMigrationVerify | Independently reconcile migrated metadata |

The utility must remain excluded from the production
application artifact.

The migration tasks must not execute automatically during
normal builds, tests, or application startup.

Migration commit must not be repeated against an already
populated destination.

The migration utility is rehearsal tooling and is not a
qualified production migration orchestrator.

## Backup and recovery qualification

### Local backup and restore evidence

| Verification | Result |
|---|---|
| PostgreSQL logical backup creation | PASS |
| PostgreSQL backup checksum verification | PASS |
| PostgreSQL isolated restore | PASS |
| PostgreSQL restored row reconciliation | PASS |
| Oracle Data Pump export | PASS |
| Oracle backup checksum verification | PASS |
| Oracle isolated schema import | Completed |
| Oracle restore structure and record checks | Completed |
| Temporary restore resource cleanup | PASS |

Backup artifacts are maintained outside the source
repository.

Restore operations use isolated databases or schemas
rather than overwriting the active metadata database.

Backup credentials, database dumps, and sensitive logs
must not be committed.

### Recovery limitations

The completed rehearsal demonstrates local logical
backup and restore capabilities.

It does not establish:

- Production recovery time objective.
- Production recovery point objective.
- Full infrastructure disaster recovery.
- Recovery after application writes following cutover.
- Production failover or failback procedures.
- Complete database account and infrastructure recovery.

A production cutover requires a DBA-approved write-freeze,
backup, migration, reconciliation, rollback, and
post-cutover write-handling procedure.

## Application and authorization verification

The application was started using the dev deployment
profile with Oracle metadata runtime credentials.

| Verification | Local result |
|---|---|
| Application health | UP |
| Oracle metadata runtime access | PASS |
| Accessible project discovery | PASS |
| Logical datasource discovery | PASS |
| Environment mapping discovery | PASS |
| Project membership discovery | PASS |
| Unauthenticated request rejection | HTTP 401 |
| Unauthorized project access | HTTP 403 |
| Authorized project access | PASS |
| Unauthorized project listing isolation | PASS |

The local Basic Authentication identity does not
automatically receive project membership.

Project access remains subject to membership and
permission checks.

Enterprise IAM identity and eligibility verification
remain separate production requirements.

## Operational datasource verification

The migrated local configuration contains the following
seven operational datasource mappings:

| Project | Datasource | Engine | Environment | Connectivity |
|---|---|---|---|---|
| WING_CORE | CORE_DB | ORACLE | UAT | PASS |
| WING_CORE | CORE_DB | ORACLE | STAGE | PASS |
| WING_CORE | CORE_DB | ORACLE | STAGE2 | PASS |
| WING_CORE | CORE_DB | ORACLE | STAGE3 | PASS |
| WING_PERSONA | PERSONA_DB | ORACLE | UAT | PASS |
| WING_PERSONA | PERSONA_DB | ORACLE | STAGE | PASS |
| WING_PAYMENT | PAYMENT_DB | POSTGRESQL | STAGE3 | PASS |

Final local connectivity summary:

    Expected    : 7
    Tested      : 7
    Connected   : 7
    Unavailable : 0

All seven reported connection tests succeeded.

Connection testing does not establish authorization to
execute operational SQL or prove schema readiness.

## PostgreSQL operational database isolation

The original PAYMENT_DB mapping pointed to the legacy
PostgreSQL metadata database.

The existing dbops account was verified to have
superuser and database ownership privileges.

Using that account for operational SQL would violate
the metadata and target database security boundary.

A dedicated local operational database and restricted
database accounts were provisioned.

| Property | Configuration |
|---|---|
| Operational database | payment_db |
| Database owner | payment_owner |
| Owner authentication | NOLOGIN |
| Operational login | payment_app |
| Superuser privileges | Disabled |
| Connection limit | 5 |
| Authentication | SCRAM-SHA-256 |
| Legacy metadata database | dbops, preserved |

Role-specific PostgreSQL authentication rules were
prepended before the existing trust rules.

The rules restrict payment_app to payment_db and
require password authentication.

### Security test results

| Test | Result |
|---|---|
| Correct password authentication | PASS |
| Incorrect password rejection | PASS |
| Legacy dbops connection rejection | PASS |
| postgres database connection rejection | PASS |
| template1 database connection rejection | PASS |
| Local connection without password rejection | PASS |
| Authentication configuration syntax | PASS |

Existing trust rules for other accounts remain subject
to separate security hardening.

The PAYMENT schema and future operational execution
privileges require additional implementation and testing.

## Post-migration PAYMENT_DB cutover

The operational datasource endpoint was intentionally
changed after original metadata reconciliation.

Mapping identity:

    8d47eca7-f092-49e5-84e0-8e9b323f4202

Previous JDBC URL:

    jdbc:postgresql://127.0.0.1:5433/dbops

New JDBC URL:

    jdbc:postgresql://127.0.0.1:5433/payment_db

Approved target configuration:

    STAGE3_PAYMENT_DB_JDBC_URL=jdbc:postgresql://127.0.0.1:5433/payment_db

Vault secret reference:

    projects/WING_PAYMENT/environments/STAGE3/data-sources/PAYMENT_DB

The secret was updated to payment_app using KV v2
check-and-set protection.

The reported Vault secret version advanced from 2 to 3.

The Oracle metadata JDBC URL change was committed
through the controlled migration identity.

The original mapping identifier and Vault secret
reference remain unchanged.

The guarded update changes the JDBC URL, modification
timestamp, and row version.

The final connectivity report confirmed seven successful
connections after the cutover.

This intentional configuration change occurred after
original PostgreSQL-to-Oracle data reconciliation.

Consequently, the original source and destination
snapshots must not be expected to remain identical.

Historical Vault versions containing privileged
credentials require retention and rotation review.

## Getting started on Windows

Run from the repository root.

Verify environment configuration:

    .\scripts\run-local.ps1 -DeploymentProfile dev -ValidateOnly

Start the application:

    .\scripts\run-local.ps1 -DeploymentProfile dev

Run standard regression tests:

    .\gradlew.bat clean check integrationTest `
        --no-configuration-cache --no-daemon

Build the application artifact:

    .\gradlew.bat bootJar

Run Docker-dependent integration tests separately:

    .\gradlew.bat dockerIntegrationTest

Inspect repository changes:

    git status --short --branch
    git diff --check
    git diff --stat

Do not rerun the original migration against the
populated rehearsal destination.

## Acceptance status

| Acceptance area | Status |
|---|---|
| Oracle metadata implementation | Locally verified |
| Metadata structural reconciliation | Locally verified |
| Metadata data migration | Locally verified |
| Original snapshot reconciliation | Locally verified |
| Runtime account privilege separation | Locally verified |
| Project authorization | Locally verified |
| PostgreSQL operational isolation | Locally verified |
| Operational connectivity | Locally verified |
| Local logical backup and recovery | Rehearsed |
| Final branch regression tests | PASS |
| Production artifact inspection | PASS |
| Final feature branch commit | Pending |
| Portal integration contract approval | Pending |
| DBA architecture approval | Pending |
| Production migration procedure | Pending |
| Production disaster recovery qualification | Pending |

## Outstanding implementation requirements

- Complete final documentation and migration runbook.
- Final regression tests and artifact inspection completed.
- Confirm exact migration task source-set configuration.
- Confirm restoration of temporary local API credentials.
- Review historical Vault secret versions.
- Rotate previously exposed privileged credentials
  under an approved procedure.
- Harden remaining PostgreSQL trust authentication.
- Automate or document reproducible database provisioning.
- Qualify operational schema ownership and SQL privileges.
- Complete enterprise IAM identity verification.
- Obtain formal Portal and DBA approval.
- Qualify the production migration and recovery procedure.

These requirements must be tracked through the
implementation roadmap.

## Sign-off

Local technical implementation evidence is available
for the Oracle metadata migration and operational
connectivity rehearsal.

Formal Step 02 acceptance remains subject to final
regression evidence, repository review, and approval
by the relevant Portal and DBA owners.

| Approver | Status |
|---|---|
| Backend implementation review | Regression passed; final review pending |
| Portal contract owner | Pending |
| Database administrator | Pending |
| Security reviewer | Pending |

Do not mark production deployment as approved solely
because local connectivity tests passed.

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

## Step 02.14 - Metadata-driven operational connectivity

Verification date: 2026-12-02

Implementation checkpoint:

    f4207235403124c77f23f2d863bbd460d8cea91d

### Architecture decisions

- Mandatory Oracle metadata connectivity during startup.
- Zero static operational registrations in normal deployment profiles.
- Independent operational target approval.
- Seven approved targets in DEV, UAT, and STAGE.
- Empty production target approval policy.
- On-demand JDBC connectivity using Vault credentials.
- Static registry infrastructure retained for compatibility.
- Dynamic execution connection lifecycle deferred to a later step.

### Runtime evidence

| Verification | Result |
|---|---|
| Docker Compose configuration | PASS |
| DEV environment validation | 16 required, 0 missing |
| UAT environment validation | 22 required, 0 missing |
| STAGE environment validation | 22 required, 0 missing |
| Obsolete Oracle assignments removed | 3 |
| Metadata failure detection | PASS |
| Metadata failure duration | 30580 ms |
| Oracle failure code | 12541 |
| Metadata connectivity recovery | PASS |
| Recovery connection duration | 512 ms |
| WSO2 authentication | PASS |
| Anonymous API access | HTTP 401 |
| Authorized project inventory | 3 projects |
| Overall application health | UP |
| Liveness | UP |
| Readiness | UP |
| Targeted regression | PASS |
| Targeted regression duration | 1m 34s |
| Targeted regression exit code | 0 |

### Operational connectivity

| Project | Environment | Datasource | Engine | Duration | Result |
|---|---|---|---|---:|---|
| WING_CORE | UAT | CORE_DB | ORACLE | 146 ms | PASS |
| WING_CORE | STAGE | CORE_DB | ORACLE | 65 ms | PASS |
| WING_CORE | STAGE2 | CORE_DB | ORACLE | 61 ms | PASS |
| WING_CORE | STAGE3 | CORE_DB | ORACLE | 62 ms | PASS |
| WING_PERSONA | UAT | PERSONA_DB | ORACLE | 60 ms | PASS |
| WING_PERSONA | STAGE | PERSONA_DB | ORACLE | 65 ms | PASS |
| WING_PAYMENT | STAGE3 | PAYMENT_DB | POSTGRESQL | 170 ms | PASS |

- Expected targets: 7
- Connected targets: 7
- Unavailable targets: 0
- Connection success rate: 100%
- Average connection-test duration: 89.9 ms
- Post-connection health verification: PASS

These results describe local connectivity rehearsal, not
production performance or SQL execution qualification.

### Outstanding qualification

- Final full regression and production artifact verification.
- Negative startup process termination and port-release evidence.
- Docker-tagged test applicability and execution.
- Comprehensive secret scanning and credential rotation review.
- Temporary authentication and membership reconciliation.
- Formal Portal and DBA architecture approval.
- Production migration runner and recovery qualification.
- Enterprise IAM integration qualification.
- Operational SQL execution and rollback qualification.

The December 2 evidence supplements the historical migration
and recovery evidence recorded on December 1.

Local implementation completion does not constitute production
deployment approval.

## Step 02.14.7 - Final qualification evidence

Verification date: 2026-12-02

### Final regression

| Verification | Result |
|---|---|
| Gradle build | PASS |
| Gradle build duration | 1m 54s |
| Total verification duration | 3m 02s |
| Build exit code | 0 |
| Gradle tasks executed | 17/17 |
| Unit and context tests passed | 1563 |
| Integration tests discovered | 21 |
| Integration tests passed | 17 |
| Integration tests skipped | 4 |
| Total tests discovered | 1584 |
| Total tests passed | 1580 |
| Total failures | 0 |
| Total errors | 0 |
| Spotless verification | PASS |
| JaCoCo coverage gate | PASS |

### JaCoCo coverage

| Metric | Coverage |
|---|---:|
| Instruction | 89.44% |
| Branch | 78.63% |
| Line | 88.75% |
| Complexity | 77.39% |
| Method | 91.42% |
| Class | 96.15% |

The repository-wide minimum coverage threshold is 60%.

### Production artifact verification

Artifact:

    assurance-database-operations-0.0.1-SNAPSHOT.jar

Artifact size: 47.42 MB

SHA-256:

    C30CAFFDF020FCC53D362525E8F0DD47009C0712CCA7C9DE87710E56D6A9F7D4

| Verification | Result |
|---|---|
| Oracle migration files | 4 |
| PostgreSQL migration files | 4 |
| Migration rehearsal utility classes | 0 |
| Test class candidates | 0 |
| Sensitive filename candidates | 0 |
| Missing required entries | 0 |
| Artifact verification | PASS |

### Configuration and repository verification

| Verification | Result |
|---|---|
| Obsolete local Oracle assignments removed | 3 |
| Docker Compose configuration | PASS |
| DEV configuration validation | PASS |
| UAT configuration validation | PASS |
| STAGE configuration validation | PASS |
| Architecture documentation update | PASS |
| Git whitespace validation | PASS |
| Actual .env ignored and untracked | PASS |
| Operational connectivity | 7/7 PASS |
| Post-connection application health | PASS |
| Expected changed files | 8 |
| Unexpected changed files | 0 |

### Qualification limitations

- Four integration tests were skipped. Their identities and
  applicability must be recorded separately.
- No direct Docker tag declarations were found in the
  integration test source search.
- Dedicated Docker lifecycle qualification is not established.
- The repository contains one candidate test TLS keystore:
  src/test/resources/tls/oauth2-test.p12.
- Filename inspection is not comprehensive secret scanning.
- Negative startup process termination and port-release
  evidence remain outstanding.
- Temporary authentication and project membership changes
  require reconciliation.
- Formal Portal, DBA, and security approval remains pending.
- Production migration and recovery qualification remains pending.

### Technical conclusion

The local Oracle metadata implementation, metadata-driven
operational connectivity, configuration cleanup, regression
build, and production artifact inspection have passed.

The recorded evidence supports local technical implementation
completion, subject to final repository review and acceptance
of the documented qualification limitations.

Formal production deployment approval remains outside this
local technical conclusion.
