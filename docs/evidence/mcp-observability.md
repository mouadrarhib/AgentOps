# MCP and observability verification

Measured in [CI run 48618526585](https://github.com/mouadrarhib/AgentOps/actions/runs/48618526585) on December 10, 2026 UTC at `7b1358ff892555062e1a3d8a1dee9f2a7b622e42`. See [Surefire and reproduction](testing-and-coverage.md).

## MCP

[McpIntegrationTests](../../src/test/java/com/AgentOps/McpIntegrationTests.java) passed **5/5**. The suite enables MCP explicitly and checks protocol initialization, authenticated read-only tool discovery, bearer/Origin/transport restrictions, scoped record reads, audit behavior, invalid arguments and caller identity fields, and untrusted knowledge passages without an LLM call. The cookie integration suite also verifies MCP is disabled by default. Compose validation separately checks the enable flag and loopback port binding. None of these checks establishes desktop-client compatibility, deployed network behavior or broad interoperability. See the [MCP guide](../mcp.md).

## Observability

[AgentIntegrationTests](../../src/test/java/com/AgentOps/AgentIntegrationTests.java) passed **35/35**, including `monitoringEndpointsRequireDedicatedCredentialsAndExposeOnlySanitizedMetrics`. It tests denial of anonymous, incorrect Basic and app bearer credentials; separation of monitoring and application access; restricted health detail; expected meter families, templated URI labels, unknown-tool bucketing, mocked provider token increments and absence of fixture-sensitive markers. MCP tests separately check that direct MCP reads do not increment assistant-tool metrics.

CI `promtool check config` passed and dashboard files parsed as JSON. Separately, the [four Grafana captures](../demo/showcase.md#5-grafana-dashboards) show populated panels in the local demo. Neither check validates every panel query, alerts, or deployed telemetry. See [Prometheus config](../../docker/observability/prometheus.yml) and the [observability guide](../observability.md).
