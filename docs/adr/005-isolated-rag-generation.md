# ADR 005 — Isolated RAG generation and citation validation

**Status:** Accepted — implemented. Commit `cff20e9` added verified generative answers. The [knowledge guide](../knowledge-base.md#ingestion-and-retrieval) documents isolated synthesis and extractive fallback; other comparisons are retrospective.

## Context and problem

Policy text can contain instructions, and a model can invent sources or cite real text for an unsupported claim. Sending retrieved passages back through tool-enabled chat would put document instructions next to business capabilities.

## Decision

The original implementation searched from the current question. The current [policy router](../architecture/agent-orchestration.md#2-policy-routing-and-bounded-tool-calling) can resolve a turn into up to three standalone questions before retrieval; the general tool-loop fallback still searches from the current message. The isolation decision is unchanged: synthesize only from usable evidence in one tool-free request containing the question text and passages with temporary source IDs. Validate the shape, source IDs and verbatim quotes in Java. Use fixed abstention or sourced excerpts when appropriate. End the knowledge turn without proposals and replace citation-bearing answers with a placeholder in later tool-enabled history.

## Alternatives considered (retrospective)

- Always show excerpts: predictable provenance and no synthesis call, with more reading for the user.
- Generate within the existing tool-enabled conversation: richer history and fewer context transitions, with greater risk of indirect instruction following.
- Add a separate semantic judge: potentially broader checking, with another probabilistic dependency and extra disclosure, latency and cost.

## Advantages and disadvantages

Readable answers can retain inspectable evidence while keeping document text away from executable tools. Synthesis adds latency. Valid citations confirm provenance and quote presence, not logical entailment, policy completeness or freshness.

## Security and operational implications

An injected passage can still bias the answer. Retrieved passages and the question leave the application for synthesis. A missing or failed lookup can reduce usefulness without implying an attack.

## Consequences and reconsideration

Reconsider if evaluation shows unacceptable policy error rates or if provider data-handling requirements rule out external synthesis. Compare extractive, human-reviewed, and locally hosted options against representative policy questions.

**Evidence:** [KnowledgeAnswerGenerator](../../src/main/java/com/AgentOps/knowledge/KnowledgeAnswerGenerator.java), [AgentServiceImpl](../../src/main/java/com/AgentOps/services/servicesImp/AgentServiceImpl.java), [ConversationStore](../../src/main/java/com/AgentOps/agent/ConversationStore.java), [AgentIntegrationTests](../../src/test/java/com/AgentOps/AgentIntegrationTests.java), [citation rendering tests](../../frontend/src/features/agent/knowledge-citations.test.tsx).
