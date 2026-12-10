# ADR 008 — Optional local Prometheus and Grafana

**Status:** Accepted — implemented. Commit `107c603` and the [observability guide](../observability.md) record the local profile, security boundary and metrics. Alternatives are compared retrospectively.

## Context and problem

Operational signals are needed to separate application failures, provider latency, retrieval outcomes, and approval activity without exporting support content or making a monitoring service mandatory for development.

## Decision

Instrument the backend with Micrometer and expose Actuator health and Prometheus behind dedicated HTTP Basic authentication. Add Prometheus and four provisioned Grafana dashboards in an opt-in Compose profile. Use bounded custom dimensions and route templates rather than prompts, record IDs or arbitrary provider payloads as labels.

## Alternatives considered (retrospective)

- Logs only: simpler startup, but poorer aggregate rates, latency distributions, and comparison across subsystems.
- Hosted monitoring or a tracing-first stack: more operational capabilities, with new network and data boundaries and configuration overhead.

## Advantages and disadvantages

The shipped profile gives reproducible local visibility without third-party telemetry setup. Metrics require scrape history, histogram quantiles are estimates, and reported tokens depend on provider usage fields. There is no alerting, distributed tracing or durable telemetry outside the local volumes.

## Security and operational implications

Prometheus has no published host port and Grafana requires credentials on its loopback port. Basic credentials traverse local HTTP. Runtime metrics remain operationally sensitive, and their content restrictions do not imply the same protection for logs or stored audit data.

## Consequences and reconsideration

Reconsider deployment when shared operations need alerts, remote retention, transport encryption or tracing. Preserve bounded dimensions and review what each new signal exports.

**Evidence:** [ObservabilityMetricsConfig](../../src/main/java/com/AgentOps/config/ObservabilityMetricsConfig.java), [ObservabilitySecurityConfig](../../src/main/java/com/AgentOps/security/ObservabilitySecurityConfig.java), [scrape configuration](../../docker/observability/prometheus.yml), [Compose](../../compose.yaml), [metrics integration test](../../src/test/java/com/AgentOps/AgentIntegrationTests.java).
