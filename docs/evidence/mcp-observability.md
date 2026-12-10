# MCP and observability verification

Measured in [CI run 48579648123](https://github.com/mouadrarhib/AgentOps/actions/runs/48579648123) on December 10, 2026 UTC at `ce8170ad30680ab571ea5a0cea1a03a16a03fb9f`. See [Surefire and reproduction](testing-and-coverage.md).

## MCP

[McpIntegrationTests](../../src/test/java/com/AgentOps/McpIntegrationTests.java) passed **5/5**. The suite enables MCP explicitly and checks protocol initialization, authenticated read-only tool discovery, bearer/Origin/transport restrictions, scoped record reads, audit behavior, invalid arguments and caller identity fields, and untrusted knowledge passages without an LLM call. The cookie integration suite also verifies MCP is disabled by default. Compose validation separately checks the enable flag and loopback port binding. None of these checks establishes desktop-client compatibility, deployed network behavior or broad interoperability. See the [MCP guide](../mcp.md).

## Observability

[AgentIntegrationTests](../../src/test/java/com/AgentOps/AgentIntegrationTests.java) passed **35/35**, including `monitoringEndpointsRequireDedicatedCredentialsAndExposeOnlySanitizedMetrics`. It tests denial of anonymous, incorrect Basic and app bearer credentials; separation of monitoring and application access; restricted health detail; expected meter families, templated URI labels, unknown-tool bucketing, mocked provider token increments and absence of fixture-sensitive markers. MCP tests separately check that direct MCP reads do not increment assistant-tool metrics.

CI `promtool check config` passed and dashboard files parsed as JSON. This does not demonstrate a running scrape, correct dashboard queries or panels, alerts, or deployed telemetry. See [Prometheus config](../../docker/observability/prometheus.yml) and the [observability guide](../observability.md).
