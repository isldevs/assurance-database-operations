
# Step 04 - Enterprise Authentication

## 1. Objective

Integrate DBOPS with enterprise identity services while
preserving the existing authentication and project
authorization boundaries.

## 2. Implementation baseline

- Spring Security OAuth2 Resource Server.
- WSO2 for local Docker and POC authentication.
- Microsoft Entra ID as the target enterprise provider.
- Oracle metadata for project membership.
- Existing global authorities and project permissions.

## 3. Enterprise token contract

| Requirement | Expected contract | Status |
|---|---|---|
| Token type | API access token | Pending |
| Tenant | Approved enterprise tenant | Pending |
| Issuer | Tenant-specific trusted issuer | Pending |
| Audience | Registered DBOPS API | Pending |
| Signing keys | Trusted HTTPS JWKS endpoint | Pending |
| Algorithm | RS256, subject to IAM confirmation | Pending |
| User identity | Approved canonical directory identity | Pending |
| Delegated permission | Explicit DBOPS API scope | Pending |
| Calling application | Approved Portal BFF identity | Pending |
| Global permissions | Explicit authority mapping | Pending |
| Account eligibility | Active and eligible enterprise user | Pending |

## 4. Identity and authorization boundaries

- Never use email or display name as a stable user ID.
- Do not trust caller-provided identity headers.
- Validate issuer, signature, audience and token lifetime.
- Validate the approved enterprise tenant.
- Validate the approved calling application.
- Require delegated user identity for human operations.
- Do not treat application-only tokens as human users.
- Map Entra tenant and object identity to the approved
  canonical Portal user identity.
- Never grant project membership from token roles alone.
- Preserve database-backed project authorization.
- Reject unapproved or unknown permission mappings.

## 5. POC implementation decision

Retain the existing WSO2 authentication implementation.

Do not introduce unverified Entra claim mappings,
additional identity providers, dependencies or internal
user management.

Continue Activity Catalog development using the existing
secured POC authentication and authorization foundation.

## 6. Outstanding production requirements

- Confirm the enterprise token contract with IAM owners.
- Validate actual DEV/UAT Entra access tokens.
- Implement approved tenant and caller validation.
- Implement approved delegated permission mapping.
- Reconcile existing project membership identities.
- Verify enterprise account eligibility.
- Complete positive and negative integration tests.
- Obtain enterprise security approval.

Enterprise integration qualification remains pending.
These requirements are production release blockers.

## 7. References

- https://learn.microsoft.com/en-us/entra/identity-platform/access-token-claims-reference
- https://learn.microsoft.com/en-us/entra/identity-platform/claims-validation


## 8. Implementation progress

| Step | Status |
|---|---|
| 04.01 - Branch baseline | Completed |
| 04.02 - Existing security assessment | Completed |
| 04.03 - Proposed enterprise token contract | Documented |
| 04.04 - Principal and authority mapping | Existing POC mapping retained |
| 04.05 - POC verification and closure | Completed |

## 9. Verification evidence

Baseline commit:

    eb301d8fc298f3694696e70f00823b9f7f5c74f3

GitHub Actions run:

    46832591680

Verification date: 2026-12-02

Result: SUCCESS

Verified pipeline stages:

- Gradle Wrapper validation.
- Dependency integrity verification.
- Application compilation and packaging.
- Unit and integration testing.
- Expected test skip verification.
- Code coverage enforcement.
- Secret scanning.
- Dependency and runtime vulnerability scanning.
- Scan coverage validation.
- CycloneDX SBOM generation.
- Vulnerability enforcement.
- Artifact integrity evidence.

Static analysis remains advisory.

No application source code, dependencies, database
schemas or security configuration were modified
during Step 04.

Existing CI evidence is reused for the unchanged
application implementation.

## 10. Final decision

Step 04 is closed for POC continuation.

Existing authentication and project authorization
remain unchanged.

Enterprise token contract approval, Entra integration,
canonical identity reconciliation, delegated permission
mapping and live enterprise authentication verification
remain outstanding production release requirements.

No authentication or authorization controls are waived.

Proceed to Step 05 - Configuration and Access Management,
followed by Step 06 - Activity Catalog.
