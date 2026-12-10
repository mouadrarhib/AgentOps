# AgentOps system design

[Project README](../../README.md) · [Database design](database-design.md) · [Agent orchestration](agent-orchestration.md) · [Deployment](deployment.md)

For rationale and security evidence, see the [architecture decisions](../adr/README.md), [threat model](../security/threat-model.md), and [security controls](../security/security-controls.md).

AgentOps is a customer support workspace for orders, tickets, and published policies. It is implemented as a React frontend and a single Spring Boot backend. REST, chat, and MCP reuse the same domain services for order and ticket access. The backend owns identity, authorization, and state changes; chat providers suggest actions and generate text.

## Requirements and implementation

| Functional requirement | Implemented behavior |
| --- | --- |
| Account access | Public API registration creates a customer; the workspace provides sign-in, session restoration and logout. The API also supports profile changes. |
| Orders and tickets | Customers see their own records and can open tickets against their orders. Support and admin see broader order and ticket data and can update ticket status, priority, and assignment. The order API can create an order for the signed-in customer or, for staff, a specified customer. |
| Assistant and history | Users can start and resume owned conversations. The assistant can read visible records, offer help preparing a ticket draft, and stage ticket changes for the owner to review. |
| Policy knowledge | Administrators manage an optional shared library of page-split PDFs and section-aware Markdown. Chat routes policy questions to retrieval and can present validated citation snapshots or abstain. |
| External client integration | Optional local MCP clients can discover and call read tools using an AgentOps access JWT. |

| Non-functional requirement | Implemented mechanism and scope |
| --- | --- |
| Authorization and privacy | Spring Security establishes the request principal. Services check roles and customer ownership; conversation history and approval decisions are owner-scoped even for staff. Cookie-authenticated writes are subject to CSRF checks. |
| Integrity under retries and concurrency | A persisted conversation lease prevents overlapping active turns for the same conversation; an approval row lock and a single transaction protect the decision and ticket write. This is per-approval idempotency. |
| Bounded dependency use | Chat and embeddings have configured timeouts. The assistant caps context, output and tool use, and rejects malformed model replies. Document ingestion bounds file size, pages, and chunks. |
| Auditability and operability | Tool dispatch records an outcome and argument summary. Micrometer aggregates request and domain metrics; optional local dashboards cover the backend, providers, retrieval, and approval activity. |
| Regression verification | PostgreSQL-backed tests and deterministic AI scenarios run in CI. Live evaluation is opt-in and measures only the selected fixtures and provider routes. See [AI evaluation](../ai-evaluation.md). |

## C4 Level 1 — System context

```mermaid
flowchart LR
    customer["Customer<br/>Checks own orders, opens tickets, asks questions"]
    staff["Support or administrator<br/>Triages tickets; admin manages policies"]
    operator["Local operator<br/>Checks health and dashboards"]
    mcp["External MCP client<br/>Runs locally"]
    agentops["AgentOps<br/>Support workspace and backend"]
    chat["External chat provider<br/>OpenRouter in the local template"]
    embeddings["External embedding provider<br/>Gemini Developer API"]

    customer -->|Uses the workspace| agentops
    staff -->|Uses the workspace| agentops
    operator -->|Inspects runtime signals| agentops
    mcp -->|Calls read tools when enabled| agentops
    agentops -->|Chat completions and knowledge synthesis| chat
    agentops -->|Knowledge indexing and query embeddings| embeddings
```

## C4 Level 2 — Container architecture

```mermaid
flowchart LR
    user["Workspace user"]
    mcp["Local MCP client"]
    operator["Local operator"]
    chat["OpenRouter / compatible chat API"]
    gemini["Gemini Developer API"]

    subgraph agentops["AgentOps local system"]
        web["React SPA<br/>TypeScript and Vite"]
        api["Spring Boot API<br/>REST, chat, MCP, Actuator"]
        db[("PostgreSQL 18<br/>Business state and pgvector index")]
        metrics["Prometheus<br/>Optional metrics store"]
        dashboards["Grafana<br/>Optional dashboards"]
    end

    user -->|Browser| web
    web -->|JSON REST and multipart uploads| api
    mcp -->|Streamable HTTP and Bearer JWT| api
    api -->|JPA and JDBC| db
    api -->|Chat completions| chat
    api -->|Embedding requests| gemini
    metrics -->|HTTP Basic scrape| api
    dashboards -->|Prometheus HTTP API| metrics
    operator -->|Grafana login| dashboards
```

The SPA executes in the browser. Vite serves and proxies it during development. PostgreSQL is both the business database and the optional vector store; there is no separate vector database or model-serving container. See [Deployment](deployment.md) for port bindings and networking.

## C4 Level 3 — Spring Boot components

Arrows denote calls or data access. Authentication gates are shown separately because they accept different credentials. Domain services and content storage are shared within one process.

```mermaid
flowchart TB
    web["React workspace or REST client"]
    client["Local MCP client"]
    scraper["Prometheus"]
    db[("PostgreSQL and pgvector")]
    chat["Chat completions API"]
    gemini["Gemini embeddings"]

    subgraph boot["Spring Boot backend"]
        restAuth["REST security"]
        mcpAuth["MCP security"]
        metricAuth["Actuator security"]
        sessions["JWT, account and session services"]
        rest["MVC controllers"]
        mcp["MCP transport and read-only catalog"]
        metrics["Actuator and Micrometer"]
        agent["AgentServiceImpl"]
        router["PolicyRouter"]
        state["ConversationStore"]
        approvals["AgentApprovalService"]
        tools["AgentToolExecutor and ToolAuditService"]
        domain["OrderService and TicketService"]
        generator["KnowledgeAnswerGenerator"]
        knowledge["KnowledgeService and PgVectorStore"]
        extraction["KnowledgeExtraction"]
        adapter["AgentChatModelAdapter / Spring AI"]
        persistence["Spring Data JPA repositories"]
    end

    web --> restAuth --> rest
    client --> mcpAuth --> mcp
    scraper --> metricAuth --> metrics
    restAuth --> sessions
    mcpAuth --> sessions
    rest --> sessions & domain & approvals & knowledge & agent
    mcp --> tools
    agent --> state & router & adapter & tools & generator
    router --> adapter
    state --> approvals & domain & persistence
    approvals --> domain & persistence
    tools --> domain & knowledge & persistence
    domain --> persistence
    sessions --> persistence
    generator --> adapter
    adapter --> chat
    knowledge --> gemini & db
    knowledge --> extraction
    persistence --> db
```

| Component | Responsibility and dependency |
| --- | --- |
| Request security | [`SecurityConfig`](../../src/main/java/com/AgentOps/security/SecurityConfig.java), [`McpSecurityConfig`](../../src/main/java/com/AgentOps/security/McpSecurityConfig.java), and [`ObservabilitySecurityConfig`](../../src/main/java/com/AgentOps/security/ObservabilitySecurityConfig.java) gate REST, MCP and Actuator respectively. [`SessionJwtValidator`](../../src/main/java/com/AgentOps/security/SessionJwtValidator.java) reads session state and verifies the JWT role against the user record. |
| MVC, accounts, and domain | [Controllers](../../src/main/java/com/AgentOps/controllers/) map HTTP and validate request DTOs. [Service implementations](../../src/main/java/com/AgentOps/services/servicesImp/) manage identity, order/ticket rules, and orchestration. Customer repository queries scope record access before returning results. The React route and UI role checks are presentation controls. |
| Agent and tools | [`AgentServiceImpl`](../../src/main/java/com/AgentOps/services/servicesImp/AgentServiceImpl.java) controls rounds and branching. [`PolicyRouter`](../../src/main/java/com/AgentOps/agent/PolicyRouter.java) requests and validates a tool-free routing decision. [`AgentChatModelAdapter`](../../src/main/java/com/AgentOps/agent/AgentChatModelAdapter.java) maps Spring AI requests and validates responses. [`AgentToolExecutor`](../../src/main/java/com/AgentOps/agent/AgentToolExecutor.java) dispatches validated calls and records outcomes through `ToolAuditService`. |
| Conversation and approval state | [`ConversationStore`](../../src/main/java/com/AgentOps/agent/ConversationStore.java) owns turn claims, history, ticket draft preparation, and reply publication. [`AgentApprovalService`](../../src/main/java/com/AgentOps/services/AgentApprovalService.java) records decisions and invokes the ticket service after confirmation. |
| Knowledge pipeline | [`KnowledgeService`](../../src/main/java/com/AgentOps/knowledge/KnowledgeService.java) uses JDBC, `PgVectorStore`, and a Gemini embedding model to index and retrieve passages. [`KnowledgeAnswerGenerator`](../../src/main/java/com/AgentOps/knowledge/KnowledgeAnswerGenerator.java) makes a tool-free chat request and verifies the returned references. |
| MCP and monitoring | [`McpToolsConfiguration`](../../src/main/java/com/AgentOps/mcp/McpToolsConfiguration.java) dispatches an explicit read-only allowlist and redacts response fields. [`ObservabilityMetricsConfig`](../../src/main/java/com/AgentOps/config/ObservabilityMetricsConfig.java) and instrumentation in the components feed the Actuator Prometheus registry. |

## Protocols and trust boundaries

| Boundary | Data and enforcement |
| --- | --- |
| Workspace / REST client → backend | HTTP with JSON, or multipart for document uploads. The browser sends HttpOnly, `SameSite=Strict` auth cookies and a CSRF header on writes; API clients can send a Bearer JWT. CORS controls permitted browser origins; backend authorization is independent of CORS. |
| MCP client → backend | Stateless JSON-RPC over Streamable HTTP at `/mcp`. The separate chain requires a session-backed Bearer access JWT, checks local host and permitted origins, and bounds request bodies. Tool inputs cannot supply the actor identity. MCP cannot dispatch mutations or approvals. |
| Monitoring → backend | Prometheus polls the read-only Actuator endpoint with dedicated HTTP Basic credentials. Application JWTs cannot authenticate this path. Grafana reads Prometheus rather than the application database. |
| Backend → PostgreSQL | JDBC carries JPA queries, SQL writes, and vector searches. PostgreSQL does not identify individual HTTP users; Java binds each operation to the authenticated principal. Database operators and local Docker administrators are privileged. |
| Backend → chat provider | Routing receives the current message and up to four prior user messages without tools. General chat receives selected conversation history, tool definitions, and authorized tool results. Isolated policy synthesis receives the resolved question text and retrieved passages with temporary source IDs. A returned function request conveys no authority to read or write. |
| Backend → Gemini | With knowledge enabled, Gemini receives extracted passages during ingestion and bounded query text for embeddings. The configured model defines the embedding space; vectors are persisted and searched locally. |
| Retrieved content → model and user | An uploaded document can contain arbitrary text. The assistant isolates retrieved text in a tool-free call, validates citations, and excludes citation-bearing answers from later tool-enabled context. MCP returns passages as untrusted data; a client determines what it does with the result. |

## Current limits

- Chat is synchronous and depends on the selected provider's availability and function-response compatibility. The local template uses `openrouter/free`; the application also accepts a configured OpenAI-compatible endpoint. Free routing and quotas vary, and the tests establish no live availability or latency target.
- Retrieval uses a shared authenticated library. The model may misroute a turn or rewrite it poorly; the tool-free routing call adds a provider round trip. A correctly routed query may still miss the similarity threshold. There are no per-document access controls or built-in OCR. Replace existing documents to apply new section boundaries, and re-index when changing embedding spaces. Citation validation verifies provenance and verbatim evidence, not whether a claim follows from a quote.
- Approval idempotency is scoped to a stored UUID. It does not deduplicate independently published proposals or direct REST writes. The application does not expose an OAuth authorization server or remote MCP authorization flow.
- The repository provides a single local reference topology, incremental schema SQL, and metrics. It does not define a production deployment, availability target, automated schema baseline, alerting, or tracing.

Formal ADRs and the full threat model are deferred to Phase 3.
