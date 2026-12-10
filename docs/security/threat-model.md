# AgentOps threat model

[Project README](../../README.md) · [System design](../architecture/system-design.md) · [Security controls and verification](security-controls.md) · [Architecture decisions](../adr/README.md)

## Scope and assumptions

This model covers the checked-in local topology: the React browser workspace, Spring Boot REST and agent entry points, PostgreSQL and pgvector, optional local MCP and monitoring, and AI provider connections. It also covers the handling of credentials and evaluation artifacts in CI. It assumes the host, Docker operator, database operator, and maintainers are privileged; it does not assume that authenticated users, model outputs, uploaded text, or local client processes are trustworthy. There is no checked-in public deployment to assess.

Risks below are qualitative priorities for the current design and any move beyond local demonstration. “Reduced” means an implemented control narrows a risk. It does not establish that the threat is eliminated. Test references identify specific evidence and its limits.

## Assets and actors

| Protected asset | Examples and handling |
| --- | --- |
| Identity and credentials | Account email, PBKDF2 password hash, signed access token, refresh secret and persisted SHA-256 digest, signing key, provider keys, monitoring credentials, and publishing secrets. Auth endpoints set cookies and also return access and refresh tokens in JSON. |
| Account and support state | Orders and references, ticket details and assignments, conversation content, ticket-help offers, pending approval arguments, decisions, and ticket receipts. Conversation privacy applies even to staff. |
| Policy content and provenance | Uploaded text, document metadata, embeddings, retrieved passages, and citation snapshots. The library is shared among authenticated users when enabled. Replacing or deleting a live document does not remove prior citation snapshots. |
| Operational data and capacity | Audit actor IDs, outcomes and argument summaries; metrics, logs, database and dashboard volumes, evaluation artifacts, service availability, thread/DB capacity, and provider quotas. Metrics and audit storage are separate surfaces. |

| Actor | Intended privilege |
| --- | --- |
| Anonymous caller | Register as `CUSTOMER`, sign in or present a refresh credential; access public CSRF, liveness and API documentation routes. No authenticated business records. |
| `CUSTOMER` | Own orders, tickets, conversations and approval decisions; shared policy search when available. |
| `SUPPORT` | Broader order/ticket reads and authorized ticket management; own conversations and decisions. |
| `ADMIN` | Staff capabilities and knowledge management when enabled; does not gain access to other users' agent history or decisions. |
| Local MCP client | Uses the supplied user's Bearer access JWT; its MCP operations are limited to registered reads. The same JWT is valid at REST routes for which its user is authorized. |
| Monitoring and infrastructure operators | Dedicated monitor principal reads Actuator health and metrics; Grafana has its own login. Host, database, CI and repository maintainers have separate privileged responsibilities outside customer RBAC. |
| External providers and untrusted content | Providers receive submitted data and return output without application authority. A model, document author, or malicious client can influence inputs and outputs but does not acquire a principal by doing so. |

## Entry points and trust boundaries

- **Browser/API:** JSON REST, multipart uploads, auth cookies or a Bearer header, exact-origin CORS, browser rendering, and per-workspace client state. Backend checks still apply when a client bypasses the UI.
- **Model ingress:** User prompts, model text, function names and arguments, stored history, and retrieved content cross different trust boundaries. Tool schemas describe capabilities; service checks grant or deny access.
- **MCP:** Local HTTP listener, Host and Origin headers, Bearer credentials, strict JSON-RPC payloads, explicit read-only catalog, and downstream client processing.
- **Operator surfaces:** Actuator scrape, Grafana, local environment, database/metrics volumes, runtime logs, CI reports, and image publishing credentials.
- **External egress:** Chat requests may carry selected owned history and authorized business tool results. Policy ingestion and retrieval send text to Gemini; tool-free synthesis sends retrieved passage text to the configured chat provider. A client receiving MCP results may have its own provider connection.

### Authentication and authorization boundaries

```mermaid
flowchart TB
    browser["Browser<br/>Auth cookies and CSRF header"]
    api["REST client<br/>Bearer access JWT"]
    mcp["Local MCP client<br/>Bearer access JWT"]
    scraper["Prometheus<br/>Dedicated Basic credential"]

    subgraph app["Spring Boot trust boundary"]
        rest["REST chain<br/>CORS and applicable CSRF validation"]
        local["MCP chain<br/>Host and Origin checks"]
        identity["JWT and persisted session validation"]
        rules["Backend authorization<br/>Role, ownership and request context"]
        read["MCP read catalog"]
        metrics["Separate Actuator chain<br/>Health and metrics only"]
    end
    db[("PostgreSQL sessions and records")]

    browser --> rest --> identity
    api --> rest
    mcp --> local --> identity
    identity -->|Check session and current role| db
    identity --> rules
    local -.->|Authenticated MCP dispatch| read
    read --> rules
    rules --> db
    scraper --> metrics
```

The entry points share identity verification where appropriate, but authenticate differently. The MCP dispatch arrow is conditional on successful authentication. Monitoring credentials do not grant application roles.

### AI trust boundaries

```mermaid
flowchart TB
    prompt["Untrusted user text"]
    file["Untrusted policy document text"]
    model["External chat provider"]
    owner["Authenticated conversation owner"]

    subgraph app["Backend authority boundary"]
        router["Policy routing<br/>Tools disabled; Java validates the decision"]
        agent["Tool-enabled chat loop"]
        gate["Java tool validation and service authorization"]
        store[("Owned records and policy index")]
        retrieve["Audited read-only knowledge retrieval"]
        knowledge["Isolated knowledge synthesis<br/>Tools disabled"]
        validate["Citation and quote validation"]
        approval["Stored proposal and confirmation gate"]
        ticket[("Ticket state")]
    end

    prompt --> router
    router -->|Bounded user messages| model
    model -->|Untrusted routing decision| router
    router -->|General| agent
    router -->|Policy topics| retrieve
    agent -->|Schemas and bounded context| model
    model -->|Untrusted function requests| agent --> gate
    gate -->|Authorized read| store
    gate -->|Validated write proposal| approval
    owner -->|Confirm or reject| approval
    approval -->|Confirmed and reauthorized only| ticket
    file -->|Admin ingestion| store
    gate -->|General chat search fallback| retrieve
    retrieve -->|Search policy index| store
    retrieve -->|Usable passages and question text| knowledge
    knowledge -->|Synthesis request| model
    model -->|Structured answer candidate| validate
    validate -->|Persist evidence for owner| store
```

Knowledge output with citations is replaced by a fixed placeholder in future tool-enabled history. No retrieved passage is inserted as a business tool response. For exact request order and transaction scopes, see [Agent orchestration](../architecture/agent-orchestration.md).

### Sensitive data sent to providers

```mermaid
flowchart LR
    history["Current message and selected owned history"]
    routing["Current message and up to four prior user messages"]
    records["Authorized order and ticket read results"]
    upload["Extracted policy chunks"]
    question["Bounded knowledge query"]
    evidence["Question text and retrieved passages<br/>Temporary source IDs"]
    client["MCP client with read results"]

    subgraph external["External data handling"]
        chat["Configured chat completions API<br/>OpenRouter in local template"]
        embed["Gemini embedding API"]
        downstream["MCP client's provider, if used"]
    end

    history --> chat
    routing --> chat
    records --> chat
    evidence --> chat
    upload --> embed
    question --> embed
    client -.->|Depends on client configuration| downstream
```

These arrows show payload categories, not every request. Synthesis does not receive account records or prior turns. Caller access or refresh tokens are not intentionally forwarded as provider authentication; the backend uses separate provider keys. Users or administrators can still enter sensitive material into prompt text or uploaded content. AgentOps does not enforce provider retention, routing or downstream client handling.

## STRIDE threat analysis

**S** spoofing · **T** tampering · **R** repudiation · **I** information disclosure · **D** denial of service · **E** elevation of privilege.

| Threat and affected component | STRIDE and impact | Implemented mitigation | Automated evidence and residual risk |
| --- | --- | --- | --- |
| **T01. Authentication bypass** — REST and MCP security chains | S/E: unauthorized session or business access. | HS256 validation, issuer/expiry and required claim checks, live session and current-role check; explicit credential handling per chain. | `AuthIntegrationTests` rejects malformed, tampered and expired tokens; `McpIntegrationTests` rejects missing, invalid and cookie-only credentials. This does not test signing-key compromise, delegated trust, or a future proxy. |
| **T02. Session hijacking and JWT theft/replay** — browser, auth API, MCP client | S/I: reuse of stolen credentials. | HttpOnly and scoped Strict cookies, short-lived access tokens bounded by session expiry, hashed refresh secret with row-locked rotation, logout and password-change revocation. | `AuthIntegrationTests` covers refresh replay, concurrent rotation and revocation; `AuthCookieIntegrationTests` checks flags and clearing. A stolen access token remains replayable until expiry or revocation; there is no sender binding. The MCP token is also a REST credential. Auth JSON contains both tokens even for browser sign-in. |
| **T03. CSRF** — cookie writes, refresh and approval | T/E: browser acts under a user's session without their intent. | CSRF header validation for applicable cookie-authenticated writes, including cookie refresh even if an authorization header is present; `SameSite=Strict` cookies and exact CORS origins. | `AuthCookieIntegrationTests`, `CorsIntegrationTests` and the agent approval tests cover these branches. CORS is not authorization, and these checks do not protect against trusted-origin script compromise. |
| **T04. Cross-account disclosure** — orders, tickets, conversations and MCP | I/E: one customer reads another's records or pagination totals. | Owner-scoped repository queries before pagination; private agent conversations; MCP shares those reads and sanitizes not-found/denied results. | `OrderIntegrationTests`, `TicketIntegrationTests`, `AgentIntegrationTests`, `McpIntegrationTests`, and offline security fixtures cover representative access. Staff access is intentionally broad; there is no tenant isolation layer. New endpoints need equivalent checks. |
| **T05. Broken access control or unauthorized ticket changes** — REST and chat write paths | T/E: role overreach or mutation from a forged proposal. | Ticket service enforces staff-only update, allowed assignees and authorized orders. Server-owned proposals require owner decisions with current permission checks. Knowledge administration requires `ADMIN`. | `TicketIntegrationTests`, `AgentIntegrationTests` and offline security fixtures cover denied writes, role/ownership changes, and admin authorization. A user with valid write authority can still make a harmful direct REST update; confirmation applies to chat proposals. |
| **T06. Approval replay and concurrent confirmation** — approval service and database | T/R: duplicate mutation or inconsistent receipt. | Owner-scoped row lock, expiry check, stored canonical arguments, and atomic commit of ticket change and decision. Terminal outcomes persist per UUID. | `AgentIntegrationTests` covers repeated and concurrent confirmation plus transaction rollback. Separate proposal UUIDs and direct ticket requests are outside the guarantee; an audit row is not a tamper-evident record. |
| **T07. Direct prompt injection** — chat input, tool executor and reply UI | T/I/E: model attempts a denied tool, exposes data, or produces misleading action text. | Role-filtered schemas, strict dispatch, service-level authorization and backend-owned approval actions. Raw HTML and images are excluded from reply rendering. | `AgentToolExecutorTests`, `AgentIntegrationTests`, and offline fixtures cover denied tool names, forged approval text and cross-account outcomes. The model can still mislead users, ask for inappropriate authorized reads, or include links in ordinary replies. |
| **T08. Indirect prompt injection** — uploaded policy text, synthesis and MCP results | T/I/E: document text influences tool choices or persuades a user/client. | Separate tool-free synthesis, strict source checking, no proposal publication on knowledge turns, placeholder in later history, and MCP excerpts labeled untrusted. | `AgentIntegrationTests`, `McpIntegrationTests`, and offline fixtures check isolation and output shape. Content can still bias an answer; external MCP clients and user-supplied follow-up text are outside that isolation. |
| **T09. Malicious document ingestion** — admin uploads, PDF parsing and embedding | T/D/I: resource pressure, poisoned index, or sensitive text sent upstream. | Admin gate and cookie CSRF; accept bounded text PDFs/UTF-8 Markdown; file/page/chunk and embedding-batch limits; reject encrypted PDFs and invalid vectors; versioned atomic writes. | `KnowledgeExtractionTests` and `AgentIntegrationTests` exercise selected rejection and persistence cases. No parser sandbox, malware scan, or content classification is defined. Size limits do not prove bounded parsing cost or trusted policy content. |
| **T10. Hallucinations and fabricated citations** — generator and UI | T/I: false policy statements look authoritative. | Check structured output and actual retrieved IDs and verbatim quotes; produce fixed abstention or sourced excerpts; persist evidence for inspection. Citation-bearing replies render links as text. | `AgentIntegrationTests`, `AgentEvaluationTests`, and frontend citation tests exercise fabrication, fallback and evidence rendering. A valid quote can be irrelevant, and retrieval can omit conflicts or current policies. Business chat does not receive equivalent claim verification. |
| **T11. Unauthorized MCP execution** — security chain, catalog and service dispatch | E/T/I: writes, identity spoofing or cross-account reads. | Opt-in, Bearer-only, live session validation, explicit read-only tool registration and dispatch, strict input schema and redacted records. | `McpIntegrationTests` checks catalog, missing write methods, identity-field rejection, revocation and scoped data. Read-only operations still expose permitted business data and can consume resources. No MCP-specific token scope. |
| **T12. MCP Host and Origin trust** — local HTTP boundary | S/I: requests reach MCP through an unintended browser or network path. | Loopback bind in the shipped topology, local Host allowlist, approved Inspector origins when Origin is supplied, and mandatory Bearer authentication. | `McpIntegrationTests` covers configured Host/Origin rejection and allowed origin; CI checks loopback publishing. Origin can be absent for native clients; headers are not proof of network origin or caller identity. No reverse-proxy assurance. |
| **T13. Credential or sensitive telemetry exposure** — auth JSON, config, Actuator, logs and CI | I: credential reuse or unauthorized operational/customer insight. | Dedicated read-only Actuator authentication, limited endpoint exposure, bounded metrics labels, credential-free checked-in config, provider logger suppression and sanitized error responses. | Metrics integration test checks representative private markers and credentials are absent from a scrape; auth tests check safe public errors. This is not a log or secret audit. Tool audits retain user IDs and validated business arguments; runtime environments, exception logs and response payloads require separate handling. |
| **T14. Provider failure and resource exhaustion** — auth, chat loop, knowledge, MCP and database | D: request starvation, quota depletion or delayed replies. | Per-request timeouts, tool/context/output/payload caps, per-conversation claim, bounded upload/embedding batches, no automatic provider transport retry, and scoped fallback. | `AgentIntegrationTests` covers bounds, provider errors, lease release and fallback; MCP tests cover payload limits. No application-wide per-user/IP throttling, provider spend gate, or worker isolation is defined. Evaluation budgets apply only to the harness. |
| **T15. External AI data exposure** — chat provider, Gemini and downstream MCP clients | I: authorized local content is copied beyond local control. | Server-side separate provider credentials, scoped tool reads, restricted synthesis payload, and redacted MCP record outputs. | Stubs in `AgentIntegrationTests` assert selected forwarded payloads and isolation; offline fixtures check absence of selected foreign records. These tests do not verify provider retention, transfers, route controls or prevent sensitive user-entered data from leaving. |
| **T16. Frontend cache isolation between accounts** — React and TanStack Query | I: stale previous-user data or late replies appear in another account's workspace. | Workspace remount keyed by user ID and role, with its own in-memory `QueryClient`; successful logout resets auth state. | `auth-flow.test.tsx` checks same-tab account switching and late replies. Cross-tab changes and stale identity/role views are not covered; browser cookies can change outside the current React tree. Server authorization still governs new requests. |

## Audit findings and priorities

These are gaps or residual exposures identified in the repository. The cross-tab and log concerns are based on source review; no cross-tab disclosure or secret leakage was reproduced.

| Priority | Finding | Recommended future work |
| --- | --- | --- |
| **P1 — Before any external exposure** | **T02, T11, T12, T13:** The reference profile uses local HTTP. Browser auth responses carry both tokens and MCP clients receive a reusable REST-valid JWT. No checked-in production ingress, signing-key rotation, or client-specific token audience/scope is defined. | Specify TLS ingress and proxy trust, key and session rotation, and separate browser cookie-only responses from explicit API token issuance if clients permit. Keep MCP local pending a scoped remote-auth design. |
| **P1 — Before shared or real data** | **T08–T10, T13, T15:** Knowledge access is shared; provider payloads and saved citations can retain sensitive text; audit arguments can contain business IDs. No enforced classification, provider-retention policy, or purge workflow is defined. | Define document eligibility and review, data minimization and egress rules for both providers, retention/deletion for audit and citations, and logging/redaction checks. Validate third-party and MCP client handling separately. |
| **P1 — Before shared service use** | **T09, T14:** Request caps do not bound aggregate work, and PDF extraction runs inside the backend process. | Add per-actor and ingress throttling, bounded concurrency and provider budgets, and measured upload isolation. Test saturation, graceful degradation and recovery. |
| **P2 — Expand regression coverage** | **T06, T07, T10, T16:** Existing tests cover selected outcomes. Cross-tab identity changes, evolving policy claims, long-lived sessions, and operations across multiple proposals remain distinct risks. | Add multi-tab/session-invalidation and provider-data minimization tests, review ordinary reply links, expand curated misuse and citation fixtures, and review controls before adding higher-impact actions. |
| **P2 — Strengthen operational assurance** | **T06, T13, T14:** Audit records are database rows and the local stack provides no alerting or documented restore drill. | Define role-audited event retention, dependency and log review, alert thresholds, backup/restore verification, and ownership for incident response. |

See [Security controls and verification](security-controls.md) for the implementation and test map. No application changes were made as part of this model.
