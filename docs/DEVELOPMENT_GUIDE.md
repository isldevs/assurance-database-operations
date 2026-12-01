# Developer Guide

This guide helps developers understand the Database Operations backend, make changes
consistently, and avoid sending a query to the wrong database.

## 1. What this service does

The service is the backend foundation for controlled, non-production database
operations in the Assurance Portal. Its intended lifecycle is:

```text
Project configuration
  -> Activity and script preparation
  -> Validation and approval
  -> Explicit execution request
  -> Asynchronous worker execution
  -> Verification, backup/recovery, audit, and reporting
```

The current implementation is a foundation, not the complete lifecycle. It includes
project/environment metadata APIs, central data-source metadata APIs, target connection
testing, target-pool registration, and JDBC policy. Activity management, the approval
integration, durable queue, separate worker, and backup/recovery workflows are future
work. Do not imply that creating a project or approving future work executes SQL.

## 2. Architecture at a glance

The application separates metadata persistence from
operational database connectivity.

| Component | Implementation | Responsibility |
|---|---|---|
| Metadata datasource | Oracle, Spring Boot, HikariCP | Application metadata |
| Metadata repositories | JdbcClient | Explicit metadata SQL |
| Metadata migrations | Flyway | Versioned schema changes |
| Target registry | DataSourceRegistry | Explicit registered target selection |
| Connection testing | DriverManagerDataSource, JdbcTemplate | Short-lived operational connectivity tests |
| Target approval | TargetApprovalValidator | Exact target allowlist enforcement |
| Credential resolution | HashiCorp Vault KV v2 | Operational database credentials |
| Project authorization | ProjectAuthorizationService | Membership and permission enforcement |

Oracle is the supported application metadata engine.

Oracle and PostgreSQL are supported operational database engines.

The primary Spring datasource always represents application
metadata in normal deployment profiles.

The legacy PostgreSQL metadata database remains preserved for
migration recovery and relevant integration tests.

The WSO2 PostgreSQL database is independently managed and must
not be used as the application metadata database.

### Database identity separation

| Identity | Local rehearsal account | Responsibility |
|---|---|---|
| Metadata schema owner | DBOPS_META_RH | Own metadata objects |
| Migration proxy | DBOPS_MIG_RH | Controlled schema migration |
| Runtime account | DBOPS_APP_RH | Explicit metadata permissions |
| PostgreSQL operational owner | payment_owner | Own operational database |
| PostgreSQL operational login | payment_app | Restricted target connectivity |

These account names describe the verified local environment,
not mandatory production account names.

The runtime account must not receive schema migration or
database administration privileges.

### Target registration

The existing target registry is populated from
db-operations.registrations during application startup.

Project datasource mappings describe environment-specific
operational connections.

Testing a mapped datasource does not automatically register
a long-lived execution pool.

Dynamic execution pool lifecycle management remains a future
implementation responsibility.

## 3. Choosing a JDBC API and database

`JdbcClient` and `JdbcTemplate` are Spring JDBC APIs. Neither chooses a database based
on the class or SQL statement; the `DataSource` supplied to the API determines the
database connection.

### Metadata access

Spring Boot auto-configures the primary `DataSource`, `JdbcClient`, and `JdbcTemplate`
from `spring.datasource.*`. In normal deployment profiles, this is the Oracle metadata database. Test profiles may supply isolated test datasources.

Inject the default `JdbcClient` into metadata repositories:

```java
@Repository
public class ProjectRepository {
    private final JdbcClient jdbcClient;

    public ProjectRepository(JdbcClient jdbcClient) {
        this.jdbcClient = jdbcClient;
    }

    public Optional<Project> findById(String id) {
        return jdbcClient.sql("""
                        SELECT id, project_code, project_name, owner_name, status,
                               created_at, updated_at
                        FROM db_project
                        WHERE id = :id
                        """)
                .param("id", id)
                .query(projectRowMapper)
                .optional();
    }
}
```

This injected client uses the **metadata datasource**. Use it for metadata repositories
such as projects, environments, data-source definitions, activities, script versions,
approval references, execution history, and audit records.

### Target access

For an already registered operational target, select the key explicitly and use the
`DataSource` returned by the registry:

```java
DataSourceKey key = new DataSourceKey(projectCode, environment, dataSourceCode);
RegisteredDataSource target = dataSourceRegistry.resolve(key);

JdbcTemplate targetJdbc = new JdbcTemplate(target.dataSource());
List<Map<String, Object>> rows =
        targetJdbc.queryForList("SELECT status FROM permitted_table WHERE id = ?", id);
```

The `DataSourceKey` is `(projectCode, environment, dataSourceCode)`. The registry only
resolves registrations that were loaded and approved at startup. An unknown key fails;
do not silently fall back to the metadata database or another target.

To use `JdbcClient` for a selected target, bind a client to the selected datasource:

```java
JdbcClient targetJdbcClient = JdbcClient.create(target.dataSource());
```

Do not inject the default `JdbcClient` or `JdbcTemplate` into target-execution code and
assume it will route based on project context. Do not add a global primary bean per
target. Target selection must be explicit for each operation.

### Connection testing

The connection-test flow enforces project permissions, loads the scoped datasource mapping, validates target approval, resolves its secret reference from Vault KV v2, and passes the mapping engine and URL plus Vault's
username and resolved password to `DataSourceConnectionTester`. The tester creates a target-specific
`DriverManagerDataSource` and `JdbcTemplate` for that one connection test. It does not
use the metadata JDBC connection and does not add the tested datasource to the long-lived
registry.

This short-lived connection-test implementation is separate from the Hikari pool
registry. When dynamic target registration is implemented, connection tests should
continue to be distinguished from managed execution pools.

### Vault secret references

secretRef is a relative KV v2 secret path, not a credential
or mount name.

The application generates it from the configured secret
path template and the project, environment, and datasource
codes.

Example:

    projects/WING_PAYMENT/environments/STAGE3/data-sources/PAYMENT_DB

The dev profile uses the kv mount.

The corresponding local Vault API path is:

    /v1/kv/data/projects/WING_PAYMENT/environments/STAGE3/data-sources/PAYMENT_DB

Each secret requires username and password fields.

Clients must not submit operational credentials when
creating datasource mappings.

Local Vault is exposed on loopback at 127.0.0.1:8200 and
uses persistent Docker storage.

Deployed environments require TLS, approved Vault storage
and availability configuration, workload authentication,
narrowly scoped access policies, and auditing.

Never use a root token as the deployed application's
Vault credential.

Secret updates must preserve unrelated fields and use
version checking where applicable.

Historical secret versions require retention and
credential rotation review after privileged credentials
have been replaced.

### API selection guide

| Work | Preferred approach | Datasource to bind |
|------|--------------------|--------------------|
| Metadata CRUD and metadata joins | `JdbcClient` | Primary metadata datasource |
| Metadata batch, streaming, or low-level callbacks | `JdbcTemplate` | Primary metadata datasource |
| Target connection test | `JdbcTemplate` / JDBC | Short-lived datasource built from the selected project/environment mapping |
| Target SQL execution | `JdbcTemplate` / JDBC in the worker | Registry-resolved target datasource |
| Script syntax/policy validation | SQL parser and policy service | No target connection unless a controlled check requires one |
| Engine-specific backup/restore | Approved native database tools | Explicit target and backup storage |

`JdbcTemplate` is not a security boundary. Target execution must separately enforce
authorization, approval, script-version immutability, target allowlists, least-privilege
credentials, timeouts, result limits, concurrency limits, and auditing.

## 4. Code organization

Production Java code lives under
`src/main/java/com/company/assurance/dbops/`:

| Package | Responsibility |
|---------|----------------|
| `common/api` | Response envelope, correlation IDs, and exception mapping |
| `datasource/api` | Central data-source API, DTOs, service, and metadata repository |
| `datasource/config` | Target registration and pool configuration |
| `datasource/connection` | Pool creation, connection tests, startup diagnostics, and engine errors |
| `datasource/registry` | Explicit target lookup and pool lifecycle |
| `datasource/validation` | Target approval checks |
| `environment` | Supported environment model |
| `project` | Project hierarchy APIs and metadata |
| `security` | Profile-specific API authorization |

Keep responsibilities separated:

- Controllers handle HTTP mapping and request validation.
- Services enforce business rules and transaction boundaries.
- Repositories contain metadata SQL.
- Connection and execution components operate on explicitly selected targets.
- Request/response DTOs are separate from persistence records.

## 5. Database schema and migrations

Oracle is the authoritative application metadata engine.

Flyway owns versioned metadata schema changes.

### Migration locations

| Purpose | Location |
|---|---|
| Oracle metadata | classpath:db/migration-oracle |
| Legacy PostgreSQL | classpath:db/migration |

Both existing migration chains contain V1 through V4.

Do not modify migrations that have already been applied.

Select exactly one dialect-specific migration location.

Never execute metadata migrations against operational
Oracle or PostgreSQL targets.

### Runtime configuration

The application metadata datasource is configured through:

    METADATA_JDBC_URL
    METADATA_DB_SCHEMA
    METADATA_DB_USERNAME
    METADATA_DB_PASSWORD

These configuration names remain independent of the
database engine.

Normal application startup must use:

    METADATA_MIGRATION_ENABLED=false

The application runtime account is intentionally restricted
to explicitly granted metadata operations.

### Migration configuration

The supplemental metadata-migration profile provides
separate migration configuration.

Required migration settings:

    METADATA_MIGRATION_ENABLED
    METADATA_MIGRATION_USERNAME
    METADATA_MIGRATION_PASSWORD
    METADATA_MIGRATION_LOCATIONS

The local Oracle migration location is:

    METADATA_MIGRATION_LOCATIONS=classpath:db/migration-oracle

Migration credentials must remain separate from the
application runtime credentials.

Flyway clean, automatic baseline, and automatic schema
creation must remain disabled.

Production migration execution requires an independently
approved deployment procedure.

Do not enable migrations merely to resolve application
startup or missing-table errors.

### Metadata SQL policy

- Test production-relevant repository SQL against Oracle.
- Use parameter binding rather than SQL concatenation.
- Preserve identifier compatibility and foreign-key relationships.
- Account for Oracle empty-string and NULL semantics.
- Preserve timestamp precision and time-zone semantics.
- Use explicit constraints and appropriate indexes.
- Store secret references instead of operational credentials.
- Never return database passwords or JDBC URLs in public responses.

The logical datasource catalog remains separate from each
project/environment-specific connection mapping.

See [DATABASE_DESIGN.md](DATABASE_DESIGN.md) before changing
metadata structures or repository queries.

## 6. Security and operational rules

### Authentication profiles

| Profile | Authentication | Usage |
|---|---|---|
| dev | Basic Authentication | Local development |
| uat | OAuth2 JWT resource server | UAT deployment |
| stage | OAuth2 JWT resource server | Staging deployment |
| prod | OAuth2 JWT resource server | Production application deployment |
| test | Explicit test authentication | Automated tests |
| oauth2-test | JWT resource server | OAuth2 security integration tests |
| metadata-migration | Supplemental migration configuration | Controlled metadata migration |

The prod application profile does not authorize operations
against production database targets.

Unsupported authentication profile combinations must not
provide unrestricted API access.

The obsolete local and oauth2 deployment profiles are not
the current deployment configuration.

### Project authorization

- Resolve the actor from the authenticated security principal.
- Enforce project membership and applicable permissions.
- Filter project listings according to actor access.
- Protect project details, environment mappings, datasource
  mappings, connection testing, and membership operations.
- Return HTTP 401 for authentication failures.
- Return HTTP 403 for authenticated but unauthorized access.
- Do not trust creator identity supplied by API clients.

The development Basic Authentication account does not
automatically receive membership in every project.

Enterprise IAM identity verification and eligibility checks
must be completed before production membership management
is enabled.

### Operational target security

Operational connections must resolve the exact project,
environment, datasource code, database engine, and JDBC URL.

The approved target configuration must match the stored
mapping exactly.

Validate target approval before resolving credentials and
establishing operational connections.

Use restricted database accounts and never reuse the
metadata runtime or migration credentials.

Do not grant database superuser privileges to operational
execution accounts.

The local PAYMENT_DB target uses payment_db and payment_app.

The legacy dbops database is preserved for recovery and
must not receive operational SQL execution.

### Credential protection

- Store operational credentials in Vault.
- Use narrowly scoped Vault policies.
- Never log passwords, tokens, or sensitive SQL parameters.
- Do not expose internal database exception messages.
- Review historical secret versions and privileged
  credential rotation after a cutover.
- Never commit local environment files or backup artifacts.

### Execution and recovery boundaries

Creating or approving an activity must never automatically
execute SQL.

Long-running database execution belongs in an explicitly
authorized worker with durable execution state.

SQL execution must enforce immutable script versions,
approved targets, least-privilege credentials, timeouts,
concurrency controls, and audit requirements.

JDBC rollback is not a universal recovery mechanism.

Oracle DDL can implicitly commit. PostgreSQL transaction
behavior also depends on the operation being executed.

Recovery must be independently authorized, approved,
executed, and verified.

A successful connection test does not authorize SQL
execution or prove schema readiness.

## 7. Local development

### Required tools

- JDK 25.
- Checked-in Gradle Wrapper.
- Docker Desktop.
- PowerShell.
- Git.

Configure the local environment using .env.example and
the root README.

Do not overwrite an existing .env file.

Start infrastructure:

    docker compose up -d
    docker compose ps

Database account provisioning, schema migration, Vault
initialization, and operational target setup must be
completed separately when required.

Start the application:

    .\scripts\run-local.ps1 -DeploymentProfile dev

Validate environment configuration without starting
the application:

    .\scripts\run-local.ps1 -DeploymentProfile dev -ValidateOnly

### Health verification

    Invoke-RestMethod `
        -Uri "http://127.0.0.1:8081/actuator/health"

### Build and test commands

Apply source formatting:

    .\gradlew.bat spotlessApply

Run the standard regression suite:

    .\gradlew.bat clean check integrationTest `
        --no-configuration-cache --no-daemon

Build the application artifact:

    .\gradlew.bat bootJar

Run Docker-specific integration tests separately:

    .\gradlew.bat dockerIntegrationTest

The standard check task includes the configured formatting,
unit/context testing, and JaCoCo verification tasks.

Docker-specific tests require the corresponding local
infrastructure and test configuration.

### Local security restrictions

The dev profile uses Basic Authentication.

Never expose the local development API publicly.

Temporary changes to the local authentication identity
must be restored after security verification.

Do not enable metadata migrations during normal API startup.

## 8. Testing expectations

### Unit and API tests

- Test domain invariants and invalid state transitions.
- Test project membership and permission enforcement.
- Verify API success and error envelopes with MockMvc.
- Verify authentication failures return HTTP 401.
- Verify authorization failures return HTTP 403.
- Verify valid authorized access succeeds.
- Test signed JWT validation in the oauth2-test profile.

### Metadata persistence tests

- Test production-relevant SQL against Oracle.
- Validate the Oracle Flyway migration chain.
- Verify constraints, indexes, and required seed records.
- Verify runtime grants and migration account separation.
- Preserve compatibility with the legacy PostgreSQL
  migration chain where required by tests and recovery.
- Do not treat H2 or PostgreSQL compatibility tests as
  substitutes for Oracle integration tests.

### Operational connectivity tests

Verify that every connection resolves the exact approved
operational target.

Test positive and negative target approval scenarios.

Verify that operational connections never fall back to
the metadata datasource.

Verify Vault credential resolution without exposing
secret values.

The completed local rehearsal verified seven operational
connections across Oracle and PostgreSQL.

Connection testing is not execution qualification.

### Migration rehearsal utility

The MetadataMigrationRehearsal utility belongs under:

    src/integrationTest/java/com/company/assurance/dbops/migration/

The utility must not be included in the production
application artifact.

Dedicated Gradle tasks provide explicit access:

    metadataMigrationDryRun
    metadataMigrationCommit
    metadataMigrationVerify

The dry-run mode must roll back destination changes.

The commit mode requires an explicitly approved source
snapshot fingerprint.

The verify mode independently reconciles the committed
migration data.

These tasks must not execute automatically during standard
application builds or startup.

Do not rerun migration commit against an already populated
destination.

The original source and destination snapshots intentionally
differ after the PAYMENT_DB operational target cutover.

Do not rerun exact original-snapshot verification expecting
identical records after approved configuration changes.

### Future execution and recovery tests

- SQL execution authorization and approval enforcement.
- Immutable script and target binding.
- Concurrent execution limits.
- Statement timeout and cancellation behavior.
- Transaction boundaries and partial failures.
- Unknown execution outcomes.
- Retry and idempotency policies.
- Backup integrity and recovery qualification.
- Execution and recovery audit completeness.

Production release qualification remains separate from
local migration and connectivity testing.

## 9. Adding a feature

For each feature:

1. Define the domain behavior and authorization rules.
2. Add a Flyway migration when persistence changes.
3. Implement domain/service logic and focused unit tests.
4. Add repository SQL with parameter binding for metadata operations.
5. Add request/response DTOs and controller routes.
6. Add audit events for meaningful operational state changes.
7. Add integration tests for persistence and API behavior.
8. Update this guide and the relevant technology decision.

Before using a JDBC client in new code, answer two questions in the code review:

1. Is this a metadata operation or a target database operation?
2. Which exact `DataSource` is bound to the `JdbcClient` or `JdbcTemplate`?

If the target cannot be identified explicitly, do not implement execution against it yet.
