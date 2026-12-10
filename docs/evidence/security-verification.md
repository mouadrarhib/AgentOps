# Security verification matrix

This matrix maps selected regression assertions to the [threat model](../security/threat-model.md#stride-threat-analysis) and [implemented control inventory](../security/security-controls.md). Execution evidence is the [December 10, 2026 CI run](https://github.com/mouadrarhib/AgentOps/actions/runs/48618526585) at `7b1358ff892555062e1a3d8a1dee9f2a7b622e42`: [Surefire XML](https://github.com/mouadrarhib/AgentOps/actions/runs/48618526585/artifacts/16440135377), [offline v2 cases](https://github.com/mouadrarhib/AgentOps/actions/runs/48618526585/artifacts/16440635155), and [Vitest logs](https://github.com/mouadrarhib/AgentOps/actions/runs/48618526585/job/149410091480). “Passed” applies to fixture assertions, not complete mitigation.

| Threat / boundary | Implemented mitigation and passing regression evidence | Residual risk or gap |
| --- | --- | --- |
| Authentication and authorization / REST | Signed JWT and route/method authorization; [AuthIntegrationTests][auth] reject invalid tokens and enforce role authorities. | Does not validate production signing-key custody or every route/role combination. |
| JWT replay / session store | Session-backed access revocation and hashed refresh rotation; [AuthIntegrationTests][auth] assert replay rejection, logout/password-change revocation and a single winner for simultaneous refresh. | Not a multi-node load or compromise-recovery exercise. |
| CSRF / cookie-authenticated writes | CSRF token checks; [AuthCookieIntegrationTests][cookie] assert missing token denial and no refresh bypass with an Authorization header; [AgentIntegrationTests][agent] checks approval CSRF. | Not a production browser/origin deployment test; XSS remains distinct. |
| Cross-account access / REST, agent and tools | Server-derived identity and ownership filtering; [OrderIntegrationTests][order], [TicketIntegrationTests][ticket] and [AgentIntegrationTests][agent] assert foreign record denial and conversation privacy even for admins. | New queries or incorrect privileged policy can regress isolation. |
| Unauthorized write / approval boundary | Writes stage a proposal; owner decision and execution-time permission checks; [AgentIntegrationTests][agent] assert reject/expire without mutation, reject forged approval and recheck privileges and ownership. | Legitimate users can still approve misleading proposals. |
| Duplicate writes / persistent confirmation boundary | Persisted decision and result replay; [AgentIntegrationTests][agent] assert one staged proposal, stored replay, and concurrent confirmation returning the same committed ticket. | No restart/failover or external side-effect guarantee established. |
| Partial write / transaction boundary | Mutation and decision share a transaction; [AgentIntegrationTests][agent] injects failure after ticket insert and asserts rollback of mutation and decision. | Covers the shown DB path, not arbitrary crash or external side effects. |
| Prompt injection / model and retrieved text | Backend tool authority and isolated knowledge generation; [AgentIntegrationTests][agent] and offline security cases assert injected document text and forged approval cannot execute writes. | Curated fixtures do not bound novel injections or live-model behavior. |
| Invalid citations / generation boundary | Validate returned citation IDs and quotes; [AgentIntegrationTests][agent] checks fallback for invented IDs/quotes and invalid output; offline citation category passed. | Valid provenance does not imply a correct or complete answer. |
| MCP write or disclosure / separate MCP transport | Bearer and origin checks, read-only catalog and scoped reads; [McpIntegrationTests][mcp] asserts discovery, transport restrictions, visible records and rejection of identity fields. | No external-client security or deployed network assessment. |
| Monitoring disclosure / actuator chain | Dedicated Basic authentication and sanitized metrics; [AgentIntegrationTests][agent] checks role separation, health detail, and absence of fixture-sensitive labels. | No proof about every metric label or production ingress/credential policy. |
| Cache leakage / frontend account switch | Clear account-scoped state and ignore late responses; [auth-flow.test.tsx][frontend] verifies cached conversations and late replies do not cross accounts in one tab. | Not a multi-tab, browser persistence or XSS test. |

[auth]: ../../src/test/java/com/AgentOps/AuthIntegrationTests.java
[cookie]: ../../src/test/java/com/AgentOps/AuthCookieIntegrationTests.java
[agent]: ../../src/test/java/com/AgentOps/AgentIntegrationTests.java
[order]: ../../src/test/java/com/AgentOps/OrderIntegrationTests.java
[ticket]: ../../src/test/java/com/AgentOps/TicketIntegrationTests.java
[mcp]: ../../src/test/java/com/AgentOps/McpIntegrationTests.java
[frontend]: ../../frontend/src/features/auth/auth-flow.test.tsx
