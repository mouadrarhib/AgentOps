# ADR 009 — Authenticated read-only MCP for local clients

**Status:** Accepted — implemented. Commit `3d3a378` and the [MCP implementation guide](../mcp.md#architecture-and-verification) record the transport, read-only dispatch, and local boundary. Alternatives are compared retrospectively.

## Context and problem

Local MCP clients need structured access to support records and knowledge excerpts. A client or its model must not gain the ability to mutate tickets or claim a different user identity.

## Decision

Keep `/mcp` disabled by default. When enabled, use stateless Streamable HTTP with AgentOps Bearer access JWT validation per request and local Host/Origin checks. Use an explicit read-only catalog, strict arguments and shared service authorization. Redact customer and assignee IDs from record results. Return knowledge excerpts as untrusted data without calling the chat provider.

## Alternatives considered (retrospective)

- REST only: smaller exposed surface, but clients need custom support for tool discovery and invocation.
- Mirror all assistant tools in MCP: more workflow coverage, with a larger authority boundary and approval protocol requirements.
- Remote MCP with separately scoped OAuth authorization: allows narrower client permissions, but requires an authorization design, deployment controls and client lifecycle support absent from the local stack.

## Advantages and disadvantages

The endpoint interoperates with supported local clients and reuses ownership rules without exposing writes. Tokens must be supplied and renewed outside MCP. The endpoint does not negotiate an MCP-specific token scope or control how a client uses returned data.

## Security and operational implications

Loopback binding and header checks are defense in depth; Bearer authentication and business authorization remain mandatory. A client holds an access token that also works against the REST API. “Read-only” describes the MCP business surface; dispatched calls can still write audit records.

## Consequences and reconsideration

Reconsider for remote access, client-specific scopes, a separate credential lifecycle, or tools with side effects. Do not widen exposure by simply placing the existing local endpoint behind a public proxy.

**Evidence:** [McpSecurityConfig](../../src/main/java/com/AgentOps/security/McpSecurityConfig.java), [McpToolsConfiguration](../../src/main/java/com/AgentOps/mcp/McpToolsConfiguration.java), [AgentToolExecutor](../../src/main/java/com/AgentOps/agent/AgentToolExecutor.java), [McpIntegrationTests](../../src/test/java/com/AgentOps/McpIntegrationTests.java).
