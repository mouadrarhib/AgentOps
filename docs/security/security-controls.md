# AgentOps security controls and verification

[Threat model and priorities](threat-model.md) · [Architecture decisions](../adr/README.md) · [System design](../architecture/system-design.md)

This inventory describes the checked-in implementation, not a production assurance claim. Test links identify assertions reviewed in source; application suites were not rerun for this documentation change. Provider stubs and deterministic evaluation fixtures do not verify third-party behavior or deployment configuration.

| Boundary | Implemented control and source | Automated evidence and limits |
| --- | --- | --- |
| REST identity and session (T01–T03) | [REST security chain](../../src/main/java/com/AgentOps/security/SecurityConfig.java), [session JWT validator](../../src/main/java/com/AgentOps/security/SessionJwtValidator.java), [cookies](../../src/main/java/com/AgentOps/security/AuthCookies.java) and [session service](../../src/main/java/com/AgentOps/services/servicesImp/AuthSessionServiceImpl.java) validate JWTs against active sessions, rotate persisted refresh digests under lock, revoke sessions and enforce CSRF for applicable cookie writes. | [Auth integration](../../src/test/java/com/AgentOps/AuthIntegrationTests.java), [cookie integration](../../src/test/java/com/AgentOps/AuthCookieIntegrationTests.java), [CORS integration](../../src/test/java/com/AgentOps/CorsIntegrationTests.java). No sender binding or ingress verification. |
| Business authorization (T04–T05) | [Order service](../../src/main/java/com/AgentOps/services/servicesImp/OrderServiceImpl.java), [ticket service](../../src/main/java/com/AgentOps/services/servicesImp/TicketServiceImpl.java) and [conversation store](../../src/main/java/com/AgentOps/agent/ConversationStore.java) apply role and ownership rules beyond route authentication. Staff visibility is intentional; conversation ownership is separate. | [Order](../../src/test/java/com/AgentOps/OrderIntegrationTests.java), [ticket](../../src/test/java/com/AgentOps/TicketIntegrationTests.java), and [assistant integration](../../src/test/java/com/AgentOps/AgentIntegrationTests.java) exercise representative denied and allowed paths, not future endpoints. |
| Tool dispatch and approval (T05–T08) | [Executor](../../src/main/java/com/AgentOps/agent/AgentToolExecutor.java) validates tool calls; [approval service](../../src/main/java/com/AgentOps/services/AgentApprovalService.java) and [repository](../../src/main/java/com/AgentOps/repositories/AgentApprovalRepository.java) bind decisions to the owner and serialize confirmation. | [Executor tests](../../src/test/java/com/AgentOps/AgentToolExecutorTests.java) and [assistant integration](../../src/test/java/com/AgentOps/AgentIntegrationTests.java) cover denied calls, forged approval text, replay and concurrent decisions. The idempotency guarantee is per proposal UUID, not per business intent. |
| Knowledge ingestion, generation and display (T08–T10, T15) | [Extraction](../../src/main/java/com/AgentOps/knowledge/KnowledgeExtraction.java), [knowledge service](../../src/main/java/com/AgentOps/knowledge/KnowledgeService.java), [answer generator](../../src/main/java/com/AgentOps/knowledge/KnowledgeAnswerGenerator.java) and [message renderer](../../frontend/src/features/agent/AssistantMessage.tsx) bound ingestion, isolate synthesis from tools, validate sources and render citation evidence. | [Extraction tests](../../src/test/java/com/AgentOps/knowledge/KnowledgeExtractionTests.java), [assistant integration](../../src/test/java/com/AgentOps/AgentIntegrationTests.java), [citation UI tests](../../frontend/src/features/agent/knowledge-citations.test.tsx) and [evaluation](../../src/test/java/com/AgentOps/evaluation/AgentEvaluationTests.java). Provenance is not entailment, malware detection or provider-retention assurance. |
| MCP (T11–T12, T14–T15) | [MCP security chain](../../src/main/java/com/AgentOps/security/McpSecurityConfig.java) checks enablement, headers, access credentials and transport bounds; [catalog](../../src/main/java/com/AgentOps/mcp/McpToolsConfiguration.java) exposes scoped reads through application services. | [MCP integration](../../src/test/java/com/AgentOps/McpIntegrationTests.java) covers credential rejection, Host/Origin, payloads and record access. It does not model a public proxy or client-side handling. |
| Telemetry and capacity (T13–T14) | [Actuator security](../../src/main/java/com/AgentOps/security/ObservabilitySecurityConfig.java), [metrics configuration](../../src/main/java/com/AgentOps/config/ObservabilityMetricsConfig.java), and [turn orchestration](../../src/main/java/com/AgentOps/services/servicesImp/AgentServiceImpl.java) separate monitor access and bound individual turns. | [Assistant integration](../../src/test/java/com/AgentOps/AgentIntegrationTests.java) checks dedicated credentials, selected sensitive markers, provider failures and request bounds. No aggregate load, retention or log assurance follows. |
| Browser account changes (T16) | [Workspace composition](../../frontend/src/App.tsx) keys the signed-in subtree by account and role, with a separate in-memory query client. | [Auth flow](../../frontend/src/features/auth/auth-flow.test.tsx) covers account switching and late replies in one tab; cross-tab session changes remain a separate risk. |

## Human approval security lifecycle

```mermaid
flowchart TD
    proposal[Backend validates and stores proposed action] --> pending[Pending approval with owner and expiry]
    decision[User submits decision through REST] --> authenticate[Authenticate and check CSRF when applicable]
    authenticate --> lock[Find owner-scoped approval and lock row]
    pending --> lock
    lock --> state{State after lock}
    state -->|Missing or other owner| deny[Not found]
    state -->|Already decided| receipt[Return stored outcome without mutation]
    state -->|Expired| expired[Record expired without mutation]
    state -->|Pending and rejected| rejected[Record rejected without mutation]
    state -->|Pending and confirmed| check[Recheck role and execute stored arguments through ticket service]
    check -->|Success| commit[Commit ticket and approved receipt together]
    check -->|Failure| rollback[Rollback approval and ticket changes]
```

The UI is not the enforcement point. A model response cannot confirm an approval, and an authorized direct REST ticket request is not an agent approval. See [ADR 003](../adr/003-human-approval-and-idempotency.md).

## MCP security boundaries

```mermaid
flowchart LR
    client[Local MCP client with access JWT] --> bind
    subgraph backend[AgentOps backend]
        bind[Local publishing boundary] --> headers[Opt-in and Host and Origin checks]
        headers --> bearer[Bearer only and active session validation]
        bearer --> transport[Bounded JSON POST transport]
        transport --> catalog[Explicit read-only tool catalog]
        catalog --> services[Actor-scoped service reads]
        services --> result[Redacted records or untrusted excerpts]
    end
    services --> db[(PostgreSQL and audit records)]
    services -->|Knowledge query only| embedding[External embedding provider]
    result --> client
```

Host and Origin checks complement authentication, not replace it. Native clients may omit Origin. MCP does not call the chat model, but optional knowledge retrieval sends its query for embedding. See [ADR 009](../adr/009-read-only-mcp.md) and the [MCP guide](../mcp.md).

## Follow-up verification

The [current security verification matrix](../evidence/security-verification.md) links the latest CI artifacts, including **15/15 v2 offline security scenarios**. The historical Phase 3 audit at `cc1d8ac` covered 100 selected Maven tests, nine frontend tests, and 59 v1 offline scenarios, including 15 security scenarios. Neither result tests a live provider or deployed ingress.

Use the [prioritized findings](threat-model.md#audit-findings-and-priorities) to select future tests. Verify proxy behavior and HTTPS separately before changing network exposure; use controlled data for provider egress and load checks. Revisit the threat model when adding tools, roles, document visibility rules, provider routes, or externally reachable endpoints.
