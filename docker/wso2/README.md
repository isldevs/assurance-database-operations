# Assurance WSO2 IS 7.3.0 — isolated POC deployment

## Quick start (Windows, Docker Desktop Linux, PowerShell 7.3+)
Extract this archive to a NEW directory outside your existing repository. Do not replace the existing docker/wso2 directory or merge Compose projects before reviewing the changes. This package uses Compose project `dbops-wso2-poc`, its own PostgreSQL volume and a loopback-only WSO2 port 9443. Existing `dbops-wso2-postgres` is not used or migrated. If port 9443 is already occupied, stop and investigate; do not stop unrelated containers automatically.

Prerequisites: pinned PostgreSQL and WSO2 base images already available locally, Docker Compose v2 with --wait, pwsh 7.3+, curl.exe, at least 6 GiB available Docker memory. Docker build uses the pinned base and verified JDBC driver. No dependency downloads are performed by the Dockerfile.

From the extracted `wso2` directory:

```powershell
pwsh -NoProfile -File .\scripts\bootstrap.ps1 -Action Start
```

Start runs the 70 security and 93 runtime assertions on a separate disposable fresh database, then creates/starts the persistent POC database and WSO2. The runner never marks the persistent POC volume disposable. A failure stops the workflow; inspect logs locally, do not prune. Start creates random credentials once in `.local/poc.env`, and merges the checked-in TOML overlay into the pinned image's original configuration, preserving vendor-specific keys including AgentIdentity id. Do not commit or share `.local`. Protect this directory with Windows ACLs and keep a secure backup of its credentials. Docker administrators can inspect container environment variables. This is local POC credential handling, not Vault integration.

```powershell
pwsh -NoProfile -File .\scripts\bootstrap.ps1 -Action Status
pwsh -NoProfile -File .\scripts\bootstrap.ps1 -Action Stop
```

Stop preserves the POC volume. To run only the disposable fresh regression use `-Action Test`. Start can be repeated with the same credentials; it reruns fresh tests. The diagnostic readiness probe checks discovery over untrusted vendor TLS without transmitting credentials. It is not a TLS security acceptance test.

## WSO2 login and TLS

Console: https://localhost:9443/console. Administrator: `dbops-admin`. Password: the `WSO2_ADMIN_PASSWORD` entry in `.local/poc.env`. Do not paste it into logs or chat. The vendor keystore and truststore are preserved, so this package uses vendor TLS and internal key defaults for local development only. Before sending credentials, verify the server certificate against the certificate in the pinned image's configured keystore, or replace it with a locally trusted certificate with SAN localhost. Import the verified CA/certificate into the browser and Java truststore as appropriate. Never disable TLS verification in Spring or Postman. For a shared or production environment replace vendor keys and internal credentials, use managed secrets and trusted TLS, and review all WSO2 defaults. This package does not claim production TLS hardening.

## OAuth2 / SCIM2 console configuration (manual acceptance)

1. Create an OIDC application `dbops-client`, enable authorization code and PKCE (S256), disable implicit and password grants. Register the exact callback URI used by your client; for Postman use the callback shown in its OAuth2 settings. Request `openid` and only the API scopes you need. Configure JWT access tokens and the intended API audience using the application/API resource settings. Do not assume the ID token is an API access token.
2. Register API scopes/permissions for your POC and map only the authorized global permissions (`PROJECT_CREATE`, `DATASOURCE_CATALOG_MANAGE`). Project-specific roles remain in the POC metadata DB. Create synthetic admin, DBA, operator, viewer, outsider and disabled users. Do not use the WSO2 super admin as a normal application user.
3. Create a separate confidential application `dbops-identity-service` with client credentials, least-privilege SCIM2 user-read permissions and no interactive login. Store its client secret in Vault, not source or Postman exports. Test GET `/scim2/Users/{id}` with a service token and verify active/disabled behavior. Confirm that the human JWT `sub` actually corresponds to the immutable SCIM user ID before enabling project membership creation.
4. Fetch the OIDC discovery document over trusted TLS. Use its exact issuer, JWKS URI and token endpoint. Verify real access token signature algorithm, audience, expiration and authority claim format before configuring Spring. Do not guess the claim contract or disable audience validation.
5. Configure Spring Security OAuth2 Resource Server with the verified issuer and audience, explicit authority mapping and immutable subject validation. Implement SCIM2 identity lookup with the separate service credentials, bounded timeouts and fail-closed behavior. Test 401 invalid token, 403 outsider, 403 disabled membership, valid authorized requests and cross-project access. The Java application was not included in the archive, so this package does not modify or test it.

## Existing V1 database migration (optional; not required for fresh POC)

The existing initialization, migration and V1 verifier files are preserved. The historical regression runner is in `database/tests/run-regression.ps1`; it requires the original repository, exact historical Git commit, accepted source hashes and healthy permanent V1 container. It is separate from the fresh bootstrap. To use it, review and install the corrected tests into the original repository, then execute `pwsh -NoProfile -File <path-to-run-regression.ps1> -Repository D:\demo\assurance-database-operations -RunIsolated`. It must pass before any permanent migration. Take a secure backup of the permanent database (including roles), verify restore in a separate isolated cluster, stop WSO2 writers, verify cluster identity and run migration preflight before separately authorizing apply. Never point the disposable runner at the permanent container. No permanent migration or backup is automatically performed by this package.

## Validation status

All shell scripts parsed with `sh -n`; vendor and JDBC manifests verified; Compose YAML and TOML overlay parsed. Docker, PowerShell, PostgreSQL, WSO2 startup, OAuth2 and Java integration have NOT been executed in the authoring environment. The supplied files are an implementation candidate. The prior exhaustive regression matrix is not fully implemented; the historical runner includes focused negative and migration checks. Do not interpret the static checks as runtime certification.

The legacy static validator is retained as `validate-runtime-permissions.legacy.ps1` for reference only; it targets an earlier source baseline.
