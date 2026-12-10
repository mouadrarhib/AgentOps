# ADR 002 — Backend-controlled tool execution

**Status:** Accepted — implemented. Commit `15bef6f` and the [Spring AI implementation record](../AI_AGENT_IMPLEMENTATION.md#6-spring-ai-integration-and-configuration) document retaining Java-controlled execution when adopting `ChatModel`. The alternatives are compared retrospectively.

## Context and problem

A prompt or provider response can request an arbitrary tool, identity, or record. Function selection is useful for natural-language routing, but a provider response is not an authorization decision.

## Decision

Expose role-appropriate function schemas through the chat adapter without registering executable callbacks. Java validates the provider envelope, tool name, call ID and arguments, dispatches via the authenticated identity, and reuses order and ticket services. The backend limits rounds, calls and result size and records dispatched outcomes. Ticket mutation tools stage proposals instead of writing.

## Alternatives considered (retrospective)

- Framework-managed callback execution could reduce orchestration code; it would still require equivalent identity, execution policy, audit and transaction guarantees.
- A fixed user-facing command menu could make intent explicit and avoid model-selected tools, but would lose natural-language routing.

## Advantages and disadvantages

The authority boundary is inspectable and testable. AgentOps owns validation, provider compatibility, result mapping, and loop limits, and must maintain them as schemas evolve.

## Security and operational implications

Model text and function calls remain untrusted. Prompt instructions and omission of a staff-only schema are not security boundaries; service checks enforce authorization. Authorized structured records may still leave the system as provider input.

## Consequences and reconsideration

Keep new tools bounded and routed through existing permissions. Reconsider framework-managed execution only if it can preserve principal propagation, validation, approval, telemetry, and isolation with equivalent regression coverage.

**Evidence:** [AgentChatModelAdapter](../../src/main/java/com/AgentOps/agent/AgentChatModelAdapter.java), [AgentServiceImpl](../../src/main/java/com/AgentOps/services/servicesImp/AgentServiceImpl.java), [AgentToolExecutor](../../src/main/java/com/AgentOps/agent/AgentToolExecutor.java), [AgentToolExecutorTests](../../src/test/java/com/AgentOps/AgentToolExecutorTests.java), [AgentIntegrationTests](../../src/test/java/com/AgentOps/AgentIntegrationTests.java).
