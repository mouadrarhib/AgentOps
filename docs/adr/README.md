# AgentOps architecture decision records

[Project README](../../README.md) · [System design](../architecture/system-design.md) · [Threat model](../security/threat-model.md) · [Security controls](../security/security-controls.md)

These records describe architecture already implemented in AgentOps. **Accepted — implemented** means the decision describes the current code; it does not imply a historical approval meeting, a production endorsement, or a completed security review. Where a commit or implementation guide records a change, the ADR identifies that evidence. The comparative rationale and reconsideration criteria are retrospective unless explicitly attributed.

| ADR | Decision |
| --- | --- |
| [001](001-modular-monolith.md) | Keep the Spring Boot backend as a modular monolith |
| [002](002-backend-controlled-tools.md) | Keep tool validation and execution in Java |
| [003](003-human-approval-and-idempotency.md) | Persist and serialize decisions on assistant ticket proposals |
| [004](004-postgresql-pgvector.md) | Store operational and vector data in PostgreSQL |
| [005](005-isolated-rag-generation.md) | Isolate knowledge synthesis from tool-enabled chat |
| [006](006-session-backed-jwt.md) | Validate access JWTs against persisted sessions |
| [007](007-ai-evaluation-strategy.md) | Gate regressions offline and run live evaluation separately |
| [008](008-local-observability.md) | Use an optional local Prometheus and Grafana stack |
| [009](009-read-only-mcp.md) | Expose an opt-in, authenticated, read-only MCP surface |
