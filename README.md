# Assurance Database Operations

Enterprise database operations service for managing projects,
environments, operational data sources, SQL execution workflows,
approval references, and database recovery operations.

## Architecture

The application separates metadata persistence from operational
database connectivity.

| Component | Technology | Responsibility |
|---|---|---|
| Application | Java 25, Spring Boot 4 | API and business services |
| Metadata database | Oracle | Application metadata persistence |
| Metadata access | JdbcClient | Repository SQL and metadata operations |
| Schema management | Flyway | Versioned metadata migrations |
| Operational databases | Oracle, PostgreSQL | Approved database operations |
| Credential management | HashiCorp Vault KV v2 | Operational credentials |
| Connection pooling | HikariCP | Primary metadata connection pool |
| Authentication | Spring Security | Local Basic Auth and OAuth2 |
| Build | Gradle Wrapper | Reproducible builds and testing |

```mermaid
flowchart TD
    API[Database Operations API]
    SECURITY[Spring Security]
    SERVICE[Application Services]
    METADATA[Oracle Metadata]
    APPROVAL[Target Approval Validator]
    VAULT[HashiCorp Vault]
    ORACLE[Oracle Operational Targets]
    POSTGRES[PostgreSQL Operational Targets]
    LEGACY[Legacy PostgreSQL Metadata]

    API --> SECURITY
    SECURITY --> SERVICE
    SERVICE --> METADATA
    SERVICE --> APPROVAL
    APPROVAL --> VAULT
    VAULT --> ORACLE
    VAULT --> POSTGRES
    LEGACY -. Preserved for recovery [Optional] .-> METADATA
```

### Runtime datasource strategy

Normal deployment profiles contain zero static operational
datasource registrations.

Oracle metadata is the mandatory startup dependency.
Operational Oracle and PostgreSQL connections are acquired
on demand through authorized project mappings, target approval,
and Vault credential resolution.

Connection tests do not create persistent operational pools.
Dynamic SQL execution connection lifecycle management remains
a later implementation responsibility.

## Database boundaries

Oracle is the supported application metadata engine.

Oracle and PostgreSQL remain supported operational database engines.

Metadata connections must never be used to execute operational scripts.

Operational connections must never receive application metadata
Flyway migrations.

The legacy PostgreSQL metadata database is preserved for migration
verification and recovery.

## Local infrastructure

Local development uses Docker Compose.

| Service | Local endpoint | Responsibility |
|---|---|---|
| Oracle | 127.0.0.1:1523 | Metadata and local Oracle targets |
| PostgreSQL | 127.0.0.1:5433 | Local operational target and legacy metadata |
| Vault | 127.0.0.1:8200 | Operational credential storage |
| Application API | 127.0.0.1:8080 | REST API |
| Management API | 127.0.0.1:8081 | Health and management endpoints |

WSO2 Identity Server and its dedicated PostgreSQL database are
independent of application metadata persistence.

## Local setup

### Prerequisites

- JDK 25
- Docker Desktop
- PowerShell
- Git
- Gradle Wrapper included in this repository

### Configure the environment

For a fresh checkout only:

```powershell
Copy-Item .env.example .env
```

Do not overwrite an existing environment file.

Configure the metadata datasource using environment variables:

```dotenv
METADATA_JDBC_URL=jdbc:oracle:thin:@//127.0.0.1:1523/freepdb1
METADATA_DB_SCHEMA=DBOPS_META_RH
METADATA_DB_USERNAME=DBOPS_APP_RH
METADATA_DB_PASSWORD=<runtime-password>

METADATA_MIGRATION_ENABLED=false
METADATA_MIGRATION_USERNAME=DBOPS_MIG_RH[DBOPS_META_RH]
METADATA_MIGRATION_PASSWORD=
METADATA_MIGRATION_LOCATIONS=classpath:db/migration-oracle
```

The account names above represent the verified local migration
rehearsal environment. Deployment environments must use their
approved schema and account configuration.

Metadata credentials and operational credentials must remain separate.

Never commit the actual .env file, database passwords, Vault tokens,
private keys, or generated backup files.

### Start infrastructure

```powershell
docker compose up -d
docker compose ps
```

For a fresh installation, provision the metadata schema, runtime
grants, migration identity, Vault secrets, and operational accounts
before starting the application.

Docker Compose startup alone does not complete database provisioning.

### Start the application

```powershell
.\scripts\run-local.ps1 -DeploymentProfile dev
```

Normal application startup must not execute Flyway migrations.

Verify application health:

```powershell
Invoke-RestMethod `
    -Uri "http://127.0.0.1:8081/actuator/health"
```

## Metadata migrations

Oracle metadata migrations:

```text
src/main/resources/db/migration-oracle/
```

Legacy PostgreSQL migrations:

```text
src/main/resources/db/migration/
```

The PostgreSQL migration history is retained for compatibility,
migration rehearsal, and relevant test configurations.

Do not modify already-applied migrations.

Do not combine Oracle and PostgreSQL migration locations.

Schema migrations require the dedicated migration identity.
The application runtime account must not have schema creation
or administrative privileges.

Production migration execution requires a separately approved
deployment procedure.

## Operational datasource mappings

The verified local configuration contains three projects,
three logical datasources, and seven operational mappings.

| Project | Datasource | Engine | Environment |
|---|---|---|---|
| WING_CORE | CORE_DB | ORACLE | UAT |
| WING_CORE | CORE_DB | ORACLE | STAGE |
| WING_CORE | CORE_DB | ORACLE | STAGE2 |
| WING_CORE | CORE_DB | ORACLE | STAGE3 |
| WING_PERSONA | PERSONA_DB | ORACLE | UAT |
| WING_PERSONA | PERSONA_DB | ORACLE | STAGE |
| WING_PAYMENT | PAYMENT_DB | POSTGRESQL | STAGE3 |

The local PAYMENT_DB target uses a dedicated PostgreSQL database:

```dotenv
STAGE3_PAYMENT_DB_JDBC_URL=jdbc:postgresql://127.0.0.1:5433/payment_db
```

Its restricted operational login is payment_app.

The database owner is payment_owner, which has NOLOGIN.

The original dbops database remains separate and is preserved
for migration recovery.

## Vault credentials

Operational credentials are stored in Vault KV v2.

The application resolves credentials using the registered
datasource secret reference.

Example:

```text
projects/WING_PAYMENT/environments/STAGE3/data-sources/PAYMENT_DB
```

Required secret fields:

- username
- password

The configured approved JDBC URL must exactly match the
persisted datasource mapping.

Operational credentials must not be included in API requests,
application logs, or source control.

## Project APIs

| Method | Endpoint | Responsibility |
|---|---|---|
| GET | /api/v1/projects | List accessible projects |
| POST | /api/v1/projects | Create project |
| GET | /api/v1/projects/{projectId} | Project details |
| GET | /api/v1/projects/{projectId}/environments | List environments |
| POST | /api/v1/projects/{projectId}/environments | Map environment |
| GET | /api/v1/data-sources | List logical datasources |
| POST | /api/v1/data-sources | Register logical datasource |
| GET | /api/v1/projects/{projectId}/data-sources | List mappings |
| POST | /api/v1/projects/{projectId}/data-sources | Map datasource |
| POST | /api/v1/projects/{projectId}/data-sources/{mappingId}/test-connection | Verify target connectivity |
| GET | /api/v1/projects/{projectId}/members | List project members |

Project operations require authenticated identities and
applicable project-level permissions.

A successful connection test does not authorize SQL execution
or establish schema readiness.

## Local verification

The metadata migration rehearsal verified:

- 32 metadata tables.
- 284 metadata columns.
- 31 migrated or reconciled records.
- Preservation of project and datasource identifiers.
- Seven project memberships.
- Seven operational datasource mappings.
- Seven successful operational database connections.
- Local metadata backup and restore rehearsals.
- Project-level authentication and authorization.
- PostgreSQL operational account authentication and database isolation.

These results represent local development qualification,
not production deployment approval.

## Developer documentation

- [Developer Guide](docs/DEVELOPMENT_GUIDE.md)
- [Database Design](docs/DATABASE_DESIGN.md)
- [Technology Decisions](docs/TECHNOLOGY_DECISIONS.md)
- [Step 02 - Portal Contracts and Oracle Metadata](docs/STEP_02_PORTAL_AND_METADATA.md)


## Gradle maintenance

Use the checked-in Gradle Wrapper (`.\gradlew.bat` on Windows, `./gradlew` on
Linux/macOS) with JDK 25. The wrapper distribution is verified using its SHA-256
checksum. Dependency repositories are centralized in `settings.gradle`.

- `gradle/libs.versions.toml`: plugin versions, library aliases, BOM versions,
  and temporary security overrides. The Spring Boot plugin and BOM share one
  version. Libraries managed by a BOM deliberately have no individual version.
  JUnit follows Boot's BOM to remain compatible with Spring Test; the previous
  JUnit 5 pin caused a missing-method error with Spring Test 7.0.10.
- `build.gradle`: plugins, dependency scopes, native Gradle platforms and
  constraints, and task configuration. Security constraints upgrade transitive
  libraries without introducing them into configurations that do not use them.
- `gradle.lockfile`: resolved dependency versions for reproducible builds.
  Commit it alongside changes to the catalog or dependency declarations.
- `gradle.properties`: enables the configuration cache and local build cache.

For a dependency upgrade:

1. Change the appropriate version in the catalog. For a Boot upgrade, review
   its BOM and remove security overrides only after it supplies fixed versions.
2. Regenerate the locks and review the diff:
   ```powershell
   .\gradlew.bat dependencies --write-locks
   ```
3. Verify the build and rerun your vulnerability scanner:
   ```powershell
   .\gradlew.bat clean check bootJar jacocoTestReport
   ```
   The Spring context test currently needs datasource configuration. Supply the
   test database settings before running the full test suite.

Locks use strict mode: adding dependencies or resolvable configurations requires
an intentional lock update. Locks cover project dependency configurations; plugin
versions are pinned separately in the catalog. To trace a transitive dependency:

```powershell
.\gradlew.bat dependencyInsight --dependency json-smart --configuration testRuntimeClasspath
```

For a Gradle upgrade, run the wrapper task with an approved version and its
official distribution checksum, then commit all generated wrapper files:

```powershell
.\gradlew.bat wrapper --gradle-version <version> --distribution-type bin --gradle-distribution-sha256-sum <sha256>
```

## Release version

Build a production release with the version supplied by your deployment pipeline:

```powershell
.\gradlew.bat bootJar '-PreleaseVersion=1.2.3'
```

Alternatively, set the `APP_VERSION` environment variable before building. The
`releaseVersion` Gradle property takes precedence over `APP_VERSION`. Local builds
default to `0.0.1-SNAPSHOT`.

The build embeds this version as the default in `application.yaml` and uses it
for the application JAR version. The startup banner also displays the Spring Boot
version automatically.

At runtime, `APP_VERSION` overrides the version displayed in the banner. For
Kubernetes, set it in the Deployment's container configuration:

```yaml
spec:
  template:
    spec:
      containers:
        - name: assurance-database-operations
          image: your-registry/assurance-database-operations:1.2.3
          env:
            - name: APP_VERSION
              value: "1.2.3"
```

Updating this environment variable in the Deployment rolls out new pods, which
display the new version on startup. If it is absent, the banner uses the build
version. Set the image tag and `APP_VERSION` from the same pipeline release value
to keep the displayed version consistent with the deployed artifact. The runtime
override changes the displayed version; the JAR's build version stays the same.
