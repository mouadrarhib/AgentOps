# ADR 003 — Human approval and persistent idempotency

**Status:** Accepted — implemented. Commit `7695155` introduced confirmation for agent ticket writes. The [implementation record](../AI_AGENT_IMPLEMENTATION.md#7-persistence-concurrency-and-failure-semantics) describes the persistence design and failure semantics; alternative comparisons are retrospective.

## Context and problem

An AI-proposed ticket write can be wrong even when authorized. A confirmed request can be retried after a network loss or sent concurrently, and the user or target may have changed since proposal creation.

## Decision

Publish validated proposals with the completed reply. Store the requester, conversation, canonical arguments, expiry and a UUID in PostgreSQL. Lock the owner-scoped row at decision time, check expiry under the lock, and recheck permissions for a pending confirmation. Commit the ticket write and receipt together. Replays return the terminal decision and result ID for that UUID.

## Alternatives considered (retrospective)

- Execute permitted writes immediately: less interaction, no opportunity to review model-selected changes.
- Keep confirmation state in memory or the browser: simpler storage, but weaker integrity across restarts and concurrent instances.
- Require approval for every ticket write: broader review coverage, but unnecessary friction for explicit authorized REST writes outside chat.

## Advantages and disadvantages

The user can inspect the exact proposed change and recover a committed outcome after an ambiguous response. The design adds state, an expiry policy, locking, and a review step. Independent proposals remain independent.

## Security and operational implications

The model cannot approve; stored arguments are executed only through the authenticated decision path. An expired proposal cannot mutate the ticket. There is no background expiry or retention worker, and approval does not imply the user verified the business consequences.

## Consequences and reconsideration

Reconsider the workflow for high-impact actions requiring step-up authentication, separation of duties, or a durable workflow across external systems. A new operation needs its own authorization and replay policy; do not generalize per-UUID idempotency to other writes.

**Evidence:** [AgentApprovalService](../../src/main/java/com/AgentOps/services/AgentApprovalService.java), [AgentApprovalRepository](../../src/main/java/com/AgentOps/repositories/AgentApprovalRepository.java), [V001 SQL](../../src/main/resources/db/migration/V001__agent_approvals.sql), and [AgentIntegrationTests](../../src/test/java/com/AgentOps/AgentIntegrationTests.java) for owner checks, replay, concurrency and rollback.
