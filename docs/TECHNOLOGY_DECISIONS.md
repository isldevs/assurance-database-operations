# Technology Decisions – Assurance Database Operations

**Audience:** Backend / platform team  
**Purpose:** Explain which technologies this project uses, why they were chosen, and how they compare to common alternatives.  
**Scope:** Non-production Database Operations module (UAT / STAGE / STAGE2 / STAGE3).

---

## 1. Summary (one-page view)

| Area | Chosen technology | Reason |
|---|---|---|
| Language and runtime | Java 25 LTS | Modern Java platform and enterprise support |
| Framework | Spring Boot 4.1.2 | HTTP APIs, security, JDBC, and observability |
| Build | Gradle Wrapper, version catalog, dependency locking | Reproducible dependency management |
| Metadata persistence | Oracle, Flyway, JdbcClient | Portal architecture alignment and explicit SQL |
| Operational databases | Oracle and PostgreSQL | Approved multi-engine database operations |
| Target selection | DataSourceRegistry and TargetApprovalValidator | Explicit target identity and approval enforcement |
| Connection pooling | HikariCP | Controlled connection lifecycle |
| Connection testing | DriverManagerDataSource and JdbcTemplate | Isolated short-lived target validation |
| Credential management | HashiCorp Vault KV v2 | Operational credential separation |
| Authentication | Spring Security, Basic Auth, OAuth2 JWT | Profile-specific authentication |
| Authorization | ProjectAuthorizationService | Project membership and permission enforcement |
| Local infrastructure | Docker Compose | Reproducible local database and supporting services |
| Observability | Actuator, Micrometer, OpenTelemetry | Health, metrics, and tracing infrastructure |
| Testing | Boot-managed JUnit, Mockito, MockMvc, H2, Testcontainers | Layered application and database verification |
| Migration tooling | Flyway and isolated Java JDBC utility | Controlled schema and data migration |

Oracle is the supported application metadata engine.

PostgreSQL remains an operational database engine and the
legacy metadata migration source.

The selected local architecture has been rehearsed successfully.
Production deployment requires formal architecture, security,
and operational approval.

---

## 2. Java 25

### Decision

Use Java 25 as the application Java toolchain.

The Gradle build explicitly configures:

    languageVersion = JavaLanguageVersion.of(25)

Use an approved JDK distribution and patch level.

Native compilation may use an approved GraalVM Java 25
distribution where required.

Native compilation is a separate deployment capability
and must be independently verified.

### Why

- Long-term support.
- Compatibility with the selected Spring Boot release.
- Modern language features and runtime improvements.
- Strong support for enterprise JDBC and security workloads.
- Consistent application and build toolchain configuration.

### Compared to alternatives

| Option | Decision |
|---|---|
| Java 25 | Selected application toolchain |
| Earlier Java LTS releases | Not the current configured toolchain |
| Kotlin | Not required by the current module |
| Go or Node.js | Not selected for this Spring-based service |

### Example

```java
public record DataSourceKey(
    String projectCode,
    Environment environment,
    String dataSourceCode
) {
}
```

Explicit immutable target identity helps prevent accidental
database selection based only on datasource name.

---

## 3. Spring Boot 4

### Why
- Matches Assurance Portal backend standards.
- Gives us HTTP APIs, validation, security, Actuator, JDBC, Flyway integration out of the box.
- Explicit deployment profiles: `dev`, `uat`, `stage`, and `prod`; isolated `test` and `oauth2-test` profiles.

### Compared to alternatives

| Option | Pros | Cons | Fit? |
|--------|------|------|------|
| **Spring Boot** | Ecosystem, security, ops, team familiarity | Heavier than a tiny HTTP server | **Yes** |
| Quarkus / Micronaut | Fast startup, low memory | Team rewrite; different patterns | No for portal alignment |
| Plain Jakarta EE | Standards-based | More boilerplate, slower delivery | No |
| Node/NestJS | Fast iteration | Not aligned with current Java portal stack | No |

### Example – API style used here
```http
POST /api/v1/projects
GET  /api/v1/projects/{projectId}
POST /api/v1/projects/{projectId}/environments
POST /api/v1/projects/{projectId}/data-sources
```

Standard response envelope (from the module design doc):

```json
{
  "success": true,
  "data": { "projectId": "...", "projectCode": "WING_CORE" },
  "correlationId": "corr-123"
}
```

---

## 4. Build: Gradle + Version Catalog + Dependency Locking

### Why
- **Version catalog** (`gradle/libs.versions.toml`): one place for versions and library aliases.
- **Strict lockfile**: reproducible builds; intentional upgrades only.
- **Security constraints**: patch CVEs in transitive libs without waiting for a full Boot upgrade.
- Wrapper + checksum: every developer/CI uses the same Gradle.

### Compared to alternatives

| Option | Pros | Cons | Fit? |
|--------|------|------|------|
| **Gradle + catalog + locks** | Fast, flexible, reproducible | Learning curve vs Maven | **Yes** |
| Maven + BOM | Familiar to many Java teams | Weaker locking ergonomics | Possible, not current choice |
| Unlocked Gradle | Easy | “Works on my machine” / surprise CVE versions | No |

### Example – upgrade process
1. Change version in `libs.versions.toml`
2. `.\gradlew.bat dependencies --write-locks`
3. `.\gradlew.bat clean check bootJar`

---

## 5. JDBC API policy: JdbcClient vs JdbcTemplate

The service uses Spring JDBC, not JPA, for persistence. Both `JdbcClient` and
`JdbcTemplate` execute SQL through JDBC and participate in Spring-managed transactions.
They are complementary APIs, not competing database technologies.

### The distinction

| API | Use it for | Typical strengths |
|-----|------------|-------------------|
| **`JdbcClient`** | Metadata repositories and ordinary query/command code | Fluent SQL, named parameters, concise row mapping, `optional()` / `list()` |
| **`JdbcTemplate`** | Imperative database operations and lower-level JDBC workflows | Callback access to JDBC, batch/update operations, streaming, explicit statement/result-set control |
| **Native database tools** | Engine-specific backup, restore, and advanced recovery | Correct engine semantics and operational tooling |
| **SQL parser + policy checks** | Script validation before submission or execution | Syntax/policy analysis; it does not execute SQL |

`JdbcClient` is a higher-level Spring JDBC API introduced in Spring Framework 6.1.
It is built on Spring's JDBC infrastructure and uses the same transaction-bound
connections as `JdbcTemplate`. Choose based on the operation, not on assumed
performance differences.

### Project policy by feature

| Module / feature | Default implementation |
|-----------------|-------------------------|
| Project management | `JdbcClient` |
| Environment management | `JdbcClient` |
| Data-source metadata management | `JdbcClient` |
| Activity management | `JdbcClient` |
| Script package metadata and versioning | `JdbcClient` |
| Approval references and status | `JdbcClient` |
| Execution history and audit metadata | `JdbcClient` |
| Reporting | `JdbcClient`; use `JdbcTemplate` when streaming or lower-level JDBC control is needed |
| Database connection testing | `JdbcTemplate` / JDBC |
| SQL script verification | SQL parser plus policy validation; use `JdbcTemplate` only for controlled database-side checks |
| SQL script execution | `JdbcTemplate` / JDBC in the isolated worker |
| SQL rollback or compensation | `JdbcTemplate` / JDBC in the isolated worker |
| Data backup and restore | Native database tools |
| Flashback | `JdbcTemplate` / native database tools, restricted to DBA policy |
| System configuration metadata | `JdbcClient` |
| Message code metadata | `JdbcClient` |
| Data masking | `JdbcTemplate` / JDBC in the isolated worker |
| Data maintenance | `JdbcTemplate` / JDBC in the isolated worker |
| Data migration | `JdbcTemplate` / JDBC in the isolated worker |
| Data synchronization | `JdbcTemplate` / JDBC in the isolated worker |
| Schema change | `JdbcTemplate` / JDBC in the isolated worker |
| Database validation | `JdbcClient` for metadata/simple reads; `JdbcTemplate` for execution-oriented checks |
| Database housekeeping | `JdbcTemplate` / native database tools |

### Safety rules for execution features

- Metadata repositories bind all values and keep SQL explicit and reviewable.
- `JdbcTemplate` is not a SQL security boundary. Script execution requires authorization,
  parser and policy validation, allowlisted targets, least-privilege database accounts,
  statement timeouts, result limits, and audit records.
- Bind parameters are for values. Identifiers and SQL structure cannot generally be bound;
  validate those against explicit allowlists rather than concatenating untrusted input.
- Run long-running scripts in the separate worker, never synchronously in an API request.
- JDBC rollback is not a universal recovery mechanism. Oracle DDL can implicitly commit;
  use approved compensating actions or native recovery procedures instead.
- Backup artifacts should be produced and restored with engine-appropriate native tooling,
  then verified and tracked by metadata, checksums, and retention policy.

### Why not JPA for this metadata layer?

Flyway owns the schema, and metadata operations should have visible SQL, explicit joins,
and deliberate result mapping. `JdbcClient` keeps that work small and auditable without
introducing ORM entity state, implicit flushes, or relationship-loading behavior. JPA
could fit a future entity-heavy CRUD domain, but it is not the default for this operations
metadata service.

The significant performance and reliability risks are target-pool sizing, execution
concurrency, worker throughput, and backup I/O—not choosing between `JdbcClient` and
`JdbcTemplate`.

---

## 6. Two datasource roles (important architecture)

This project intentionally uses **two different database roles**:

| Role | Technology | Purpose |
|------|------------|---------|
| **Metadata DB** | Oracle + Spring datasource + JdbcClient | Store projects, envs, datasource mappings, later activities |
| **Target DBs** | Custom `DataSourceRegistry` + Hikari pools | Connect to UAT/STAGE Oracle/Postgres operational databases |

### Why not one Spring Boot datasource only?
Spring Boot’s default model is **one primary datasource**.  
Our business model is:

```text
Project WING_CORE
 ├─ UAT
 │   ├─ CORE_DB
 │   └─ PERSONA_DB
 └─ STAGE
     ├─ CORE_DB
     └─ REPORTING_DB
```

So we need **many target pools**, keyed by `(projectCode, environment, dataSourceCode)`.

### Example key
```text
WING_CORE + UAT   + CORE_DB  → pool A
WING_CORE + STAGE + CORE_DB  → pool B   (same code, different environment/target)
```

### Compared to alternatives

| Approach | Pros | Cons | Fit? |
|----------|------|------|------|
| **Custom registry + Hikari** | Exact control, budgets, approval checks | More code than Boot auto-config | **Yes** |
| AbstractRoutingDataSource | Built-in routing | Awkward for many dynamic targets + lifecycle | Partial |
| Short-lived target connection | Suitable for isolated connection tests | Connection setup overhead | Connection testing only |
| Single shared DB user for all targets | Easy | Breaks isolation and least privilege | No |

---

## 7. HikariCP

### Why
- De-facto high-performance JDBC pool in Spring Boot.
- Fast get/return of connections; low overhead.
- Supports metrics (Micrometer) used in this project.

### Example settings used in target pools
- Small `maximumPoolSize` per target (e.g. 3)
- Global budget via `db-operations.maximum-total-connections`
- Read-only advisory flag for controlled operations
- Driver timeouts for Oracle / PostgreSQL

### Compared to alternatives

| Pool | Notes |
|------|------|
| **HikariCP** | Selected pool with Spring integration |
| Tomcat / DBCP / C3P0 | Alternative pools; not selected for the current module |

---

## 8. Flyway

### Decision

Use Flyway for versioned application metadata schema management.

Maintain separate Oracle and legacy PostgreSQL migration chains.

| Purpose | Migration location |
|---|---|
| Oracle metadata | classpath:db/migration-oracle |
| Legacy PostgreSQL | classpath:db/migration |

Both migration chains contain versions V1 through V4.

Oracle is the supported application metadata engine.

The PostgreSQL chain remains available for legacy migration,
recovery, and relevant integration test scenarios.

### Migration identity

Separate the metadata schema owner, migration identity, and
application runtime identity.

The runtime account must not receive administrative or
schema migration privileges.

Normal application startup uses:

    METADATA_MIGRATION_ENABLED=false

The supplemental metadata-migration profile provides
controlled migration configuration.

Migration execution requires explicit configuration and
an approved deployment procedure.

### Safety rules

- Never change an already-applied migration.
- Never combine Oracle and PostgreSQL migration locations.
- Never apply metadata migrations to operational targets.
- Disable Flyway clean and automatic baseline.
- Provision metadata schemas through approved procedures.
- Validate schema changes on the actual target metadata engine.
- Maintain backup and recovery evidence for sensitive changes.

### Compared to alternatives

| Option | Decision |
|---|---|
| Flyway | Selected versioned SQL migration mechanism |
| Liquibase | Alternative if future requirements justify it |
| Hibernate ddl-auto | Not permitted for metadata schema ownership |
| Untracked manual DDL | Not permitted as the normal migration mechanism |

Production migration execution remains subject to
independent deployment qualification.

---

## 9. Oracle metadata and multi-engine operational databases

### Metadata database

Oracle is selected for application metadata persistence.

The application uses JdbcClient for explicit repository SQL
and Flyway for versioned schema management.

The local migration rehearsal verified Oracle 26ai with
native Boolean support, string UUID identifiers, CLOB
storage, timestamp-with-time-zone columns, and explicit
numeric range constraints.

### Legacy PostgreSQL metadata

The original PostgreSQL dbops database is retained as
a migration and recovery source.

It is not the active application metadata datasource.

Do not execute operational scripts against this legacy database.

### Operational databases

Oracle and PostgreSQL remain supported operational engines.

Operational connections must:

- Resolve the exact project, environment, and datasource key.
- Validate the configured database engine.
- Match the approved JDBC URL exactly.
- Resolve the associated Vault secret.
- Use a restricted database login.
- Never fall back to the metadata datasource.

The supported non-production operational environments are:

    UAT
    STAGE
    STAGE2
    STAGE3

Environment identifiers remain independent of database engine.

### Local PostgreSQL operational target

| Property | Configuration |
|---|---|
| Project | WING_PAYMENT |
| Environment | STAGE3 |
| Logical datasource | PAYMENT_DB |
| Database | payment_db |
| Database owner | payment_owner |
| Operational login | payment_app |
| Authentication | SCRAM-SHA-256 |
| Connection limit | 5 |

The payment_owner role has NOLOGIN.

The operational login must not receive superuser,
role creation, database creation, replication,
or BYPASSRLS privileges.

Role-specific authentication rules restrict payment_app
to payment_db.

The local connectivity and isolation tests passed.

Operational schema readiness and execution privileges
remain separate implementation requirements.

### Engine selection

| Engine | Application metadata | Operational target |
|---|---|---|
| Oracle | Supported | Supported |
| PostgreSQL | Legacy source and compatibility tests | Supported |
| H2 | Isolated automated tests only | Not supported |

Changing the metadata database engine in the future would
require an explicitly approved migration and compatibility
qualification.

---

## 10. Docker Compose

### Decision

Use Docker Compose for local development infrastructure.

The local environment includes:

- Oracle metadata and local Oracle operational connectivity.
- PostgreSQL operational connectivity and legacy metadata.
- HashiCorp Vault.
- WSO2 Identity Server and its independently managed database.

Local infrastructure reproduces the relevant database engines
without claiming equivalence to production topology,
availability, capacity, or security controls.

### Metadata configuration

Use engine-independent configuration names:

    METADATA_JDBC_URL
    METADATA_DB_SCHEMA
    METADATA_DB_USERNAME
    METADATA_DB_PASSWORD

Migration credentials are configured separately.

### Local startup

For a fresh checkout only:

    Copy-Item .env.example .env

Do not overwrite an existing environment file.

Start infrastructure:

    docker compose up -d
    docker compose ps

Provision the required database schemas, restricted accounts,
Vault secrets, and approved operational mappings.

Start the application:

    .\scripts\run-local.ps1 -DeploymentProfile dev

Normal API startup must not execute metadata migrations.

### Limitations

Local Oracle metadata and operational targets currently
share infrastructure.

The PostgreSQL operational and legacy metadata databases
also share a local PostgreSQL instance.

Logical database and account isolation do not replace
production infrastructure isolation.

Fresh-install security provisioning must be reproducible
before release qualification.

---

## 11. Security stack

### Authentication

Spring Security provides profile-specific authentication.

| Profile | Security mode |
|---|---|
| dev | Basic Authentication |
| uat | OAuth2 JWT resource server |
| stage | OAuth2 JWT resource server |
| prod | OAuth2 JWT resource server |
| test | Explicit test authentication |
| oauth2-test | JWT security integration testing |

Unsupported authentication profile combinations must
fail closed.

The prod application profile does not authorize operational
SQL against production database targets.

### Project authorization

Project membership and permissions determine access
to project-scoped resources.

Authenticated identity is derived from Spring Security.

Project listings must contain only accessible projects.

HTTP 401 represents authentication failure.

HTTP 403 represents authenticated but unauthorized access.

Enterprise IAM account verification and membership
eligibility checks require completion before production
membership management is enabled.

### Operational security

TargetApprovalValidator enforces registered approved targets.

Operational credentials are resolved from Vault KV v2.

Application responses must not expose database passwords
or internal connection configuration.

Operational connections must never use the metadata
runtime or migration identities.

Connection testing does not grant permission to execute SQL.

### Credential management

- Use narrowly scoped Vault policies.
- Require TLS for deployed Vault connectivity.
- Keep database passwords and tokens out of source control.
- Separate runtime, migration, and operational accounts.
- Do not use database superusers as operational logins.
- Review historical Vault secret versions and rotate
  previously exposed privileged credentials.
- Audit meaningful security-sensitive actions.

### Outstanding security qualification

The following remain separate release requirements:

- Enterprise IAM integration and formal identity contracts.
- Operational SQL execution permissions.
- Remaining local PostgreSQL trust authentication rules.
- Reproducible secure database account provisioning.
- Production Vault authentication and secret lifecycle.
- Formal Portal and DBA approval.

---

## 12. Observability: Actuator, Micrometer, OpenTelemetry

### Why
- Operational module must be measurable: health, pool metrics, traces.
- Separate management port (`8081`) keeps ops endpoints off the main API port.

### Compared to alternatives

| Option | Fit |
|--------|-----|
| **Actuator + Micrometer + OTLP** | Yes – Spring standard |
| Manual logging only | Insufficient for production ops |
| Vendor-only agents | Possible later, not a replacement for metrics design |

---

## 13. Testing strategy

### Test layers

| Layer | Tooling | Purpose |
|---|---|---|
| Unit | Boot-managed JUnit and Mockito | Domain and service rules |
| API integration | MockMvc and isolated test datasources | HTTP contracts and access control |
| Compatibility testing | H2 and PostgreSQL | Existing test coverage and legacy compatibility |
| Metadata qualification | Oracle | Production-relevant SQL and migration behavior |
| Target integration | Oracle and PostgreSQL | Connectivity, isolation, and engine behavior |
| Container integration | Docker and Testcontainers | Infrastructure-dependent verification |
| Security integration | Spring Security and signed JWT tests | Authentication and authorization |
| Migration rehearsal | Isolated Java JDBC utility | Data transfer and reconciliation |

The exact test framework versions are managed by the
Spring Boot dependency platform and version catalog.

H2 and PostgreSQL tests do not substitute for Oracle
metadata integration qualification.

### Regression commands

    .\gradlew.bat spotlessApply

    .\gradlew.bat clean check integrationTest `
        --no-configuration-cache --no-daemon

    .\gradlew.bat bootJar

Run container-dependent integration tests separately:

    .\gradlew.bat dockerIntegrationTest

### Migration utility

MetadataMigrationRehearsal is maintained in the
integrationTest source set.

It must not be included in the production application
artifact or run automatically during standard builds.

Dedicated tasks provide explicit migration operations:

    metadataMigrationDryRun
    metadataMigrationCommit
    metadataMigrationVerify

The original migration snapshot must not be reapplied
to an already populated destination.

### Completed local qualification

| Verification | Result |
|---|---|
| Metadata tables | 32 reconciled |
| Metadata columns | 284 reconciled |
| Metadata records | 31 reconciled |
| Project memberships | 7 preserved |
| Operational mappings | 7 preserved |
| Operational connectivity | 7 of 7 successful |
| PostgreSQL restricted account isolation | Passed |
| Local backup and restore rehearsal | Completed |

Production qualification and full disaster recovery
verification remain separate requirements.

---

## 14. Decision guide for the team (“when do we change?”)

| If the need is… | Keep / choose |
|-----------------|---------------|
| Simple metadata CRUD aligned to Flyway | **JdbcClient** |
| Very complex analytical SQL | Consider **jOOQ** |
| Large entity-heavy admin domain | Consider **JPA** for that bounded context only |
| Many target DBs per project/env | Keep **DataSourceRegistry + Hikari** |
| Blocking SQL workers + Tomcat API | Keep **JDBC** (not R2DBC) |
| Local/prod schema parity | Keep **Oracle + Flyway** |

---

## 15. Team implementation summary

1. The service provides controlled multi-project and
   multi-environment database operations.

2. Oracle stores application metadata using explicit
   JdbcClient repositories and versioned Flyway migrations.

3. Oracle and PostgreSQL operational targets are selected
   using explicit approved target identities.

4. Vault manages operational credentials independently
   of metadata database credentials.

5. Migration, runtime, and operational identities have
   separate privileges and responsibilities.

6. JdbcClient remains the default metadata persistence API.
   JdbcTemplate and native tooling are used for operations
   requiring lower-level JDBC or database-specific behavior.

7. Local PostgreSQL metadata was migrated to Oracle with
   record reconciliation, backup, and restore rehearsal.

8. The PAYMENT_DB operational target was separated from
   the legacy PostgreSQL metadata database.

9. All seven local operational datasource connection
   tests succeeded.

10. Approval, durable execution, script lifecycle, recovery,
    audit, and production qualification remain governed
    by the implementation roadmap.

---

## 16. Related documents

- [README](../README.md)
- [Database Design](DATABASE_DESIGN.md)
- [Developer Guide](DEVELOPMENT_GUIDE.md)
- [Step 02 - Portal Contracts and Oracle Metadata](STEP_02_PORTAL_AND_METADATA.md)

Consult the current approved module design and implementation
roadmap for Portal integration, SQL execution, approval,
backup, recovery, and release requirements.
