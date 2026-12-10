# ADR 001 — Modular monolith for the backend

**Status:** Accepted — implemented. The current repository layout and runtime wiring establish the decision; the rationale below is retrospective.

## Context and problem

REST, chat, and MCP need consistent access to the same order and ticket rules. Agent approval also needs an atomic change to a ticket and its decision receipt. The React workspace has its own build and browser runtime.

## Decision

Run one Spring Boot backend with package-level separation for entry points, security, domain services, agent orchestration, knowledge, and MCP. Keep React as a separate build and PostgreSQL as the persistence boundary. Reuse domain services across entry points and use calls within the process for shared business rules. The packages are logical boundaries; there is no build-time module enforcement.

## Alternatives considered (retrospective)

- Independent auth, ticket, and AI services would offer separate deployment and scaling, while adding authenticated network calls and cross-service coordination for ticket approval.
- Putting business and access rules in each controller or client would shorten individual call paths but duplicate sensitive rules.

## Advantages and disadvantages

Shared services and a local transaction simplify correctness and testing. The backend deploys and fails as one unit; slow provider calls still compete for application resources, and package boundaries depend on code discipline.

## Security and operational implications

REST, MCP, and Actuator use separate security chains in the same application. Least privilege is enforced at those boundaries and by services; in-process components share the runtime and database connection privileges.

## Consequences and reconsideration

Reconsider service extraction if measured contention, availability requirements, or ownership boundaries warrant independent operation. Preserve authorization semantics and explicitly redesign transaction boundaries before splitting ticket decisions from ticket writes.

**Evidence:** [Backend build](../../pom.xml), [service implementations](../../src/main/java/com/AgentOps/services/servicesImp/), [frontend build](../../frontend/package.json), [Compose](../../compose.yaml), [AgentIntegrationTests](../../src/test/java/com/AgentOps/AgentIntegrationTests.java), [McpIntegrationTests](../../src/test/java/com/AgentOps/McpIntegrationTests.java), and [C4 component view](../architecture/system-design.md#c4-level-3--spring-boot-components).
