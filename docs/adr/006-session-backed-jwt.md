# ADR 006 — Session-backed JWT authentication

**Status:** Accepted — implemented. Commits `2c6b6f7`, `7e26832`, and `de30089` record JWT authentication, refresh and logout, and CSRF-protected cookie support. The trade-offs below are retrospective.

## Context and problem

The browser and API clients need authenticated access, while logout, password changes, and role changes must affect credentials already issued.

## Decision

Issue HS256 access JWTs. On protected requests validate signature, issuer, required claims, expiry, and the referenced active session and current role. Store a hash of the refresh secret and rotate it under a database row lock without extending the session. Use HttpOnly, `SameSite=Strict` browser auth cookies with CSRF checks on applicable writes, or an explicit Bearer token for API clients.

## Alternatives considered (retrospective)

- Self-contained JWTs without lookup: lower request overhead, but logout and role changes would not affect already-issued tokens until expiry.
- Opaque database-backed tokens: revocable with similar lookup cost, but without the existing signed claim format.
- External identity provider: centralized MFA and identity lifecycle, with a separate operational dependency and an integration change.

## Advantages and disadvantages

JWT verification integrates with Spring Security and persisted sessions make revocation effective on later requests. Each protected request adds a database lookup. Cookies and API token responses support distinct clients but increase the number of credential-handling paths.

## Security and operational implications

The access token is still a bearer credential and can be reused while valid. Refresh rotation invalidates prior refresh secrets, not every previously issued access JWT for the session. Key custody, HTTPS and appropriate cookie settings matter beyond the loopback profile.

## Consequences and reconsideration

Reconsider with SSO or MFA requirements, multiple resource audiences, signing-key rotation requirements, or observed database lookup pressure. See the [security controls](../security/security-controls.md) for gaps and recommendations.

**Evidence:** [SecurityConfig](../../src/main/java/com/AgentOps/security/SecurityConfig.java), [SessionJwtValidator](../../src/main/java/com/AgentOps/security/SessionJwtValidator.java), [AuthSessionServiceImpl](../../src/main/java/com/AgentOps/services/servicesImp/AuthSessionServiceImpl.java), [AuthIntegrationTests](../../src/test/java/com/AgentOps/AuthIntegrationTests.java), [AuthCookieIntegrationTests](../../src/test/java/com/AgentOps/AuthCookieIntegrationTests.java).
