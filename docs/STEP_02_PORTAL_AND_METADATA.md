# Step 02 · Portal contracts and Oracle metadata

**Status:** Proposed integration contract. Portal and DBA acceptance and execution evidence are pending.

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

## Migration rehearsal

The active Flyway location is classpath:db/migration. At bc9f2cb the tracked migration history comprises V1 through V4. The Oracle baseline path cited in DATABASE_DESIGN.md is absent from that commit. V4 explicitly references the PostgreSQL public schema. Before using Oracle for application metadata, derive its migration chain from the live PostgreSQL Flyway history and shipped repository queries. Keep Oracle migrations outside the active recursive PostgreSQL location until each profile selects exactly one dialect.

1. Inventory actual applied versions, tables, columns, PK/FK types, uniqueness, defaults, indexes and ID generation. Inventory every repository query that touches these tables. Use this inventory to derive Oracle equivalents and record dialect differences.
2. Provision a disposable Oracle metadata schema isolated from every operational target. Use separate migration and runtime accounts. Record the service and schema aliases, Oracle version, JDBC driver, Flyway version and tested commit.
3. Prove clean installation through Flyway. Restart and validate the same history. Test representative reads and writes using the runtime account. Check its effective grants and verify schema DDL is denied in the disposable environment.
4. Rehearse upgrade on a consistent PostgreSQL snapshot containing synthetic projects, memberships and mapped datasources. Apply the Oracle migrations with the migration identity and load records in dependency order. Preserve deployed IDs and timestamps. Reconcile empty strings, booleans and generated ID high-water marks.
5. Compare counts and key sets in both directions, then compare role, enabled state, project/environment/datasource ownership and secret references for every mapping. Verify zero orphan relationships. Verify authorized and denied operations through the API. Record mismatches without printing secret values.
6. Rehearse restoring service to the source on a disposable copy before any real cutover. Define the write-freeze boundary and treatment of writes after switchover with the DBA. Record elapsed time and attach results.

## Getting started on Windows

Run from the repository root. These commands print tracked paths and migration configuration references.

```powershell
git status --short --branch
git ls-files -- src/main/resources/db/migration database/schema/oracle
git grep -n -e 'classpath:db/migration' -- src/main/resources
```

## Sign-off

Record portal owner and DBA decisions, environment, commit, exact rehearsal commands, clean-install and upgrade results, reconciliation results and effective grant checks. Step 02 passes after the owners confirm the contracts and the real-engine evidence satisfies these checks.
