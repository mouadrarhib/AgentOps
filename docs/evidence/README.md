# Engineering evidence — Phase 4

**Measured** means an execution artifact was inspected. **Reported** means a source states a value without sufficient independent provenance. **Unavailable** means no suitable result was found for this snapshot. The primary CI measurement is [run 48579648123](https://github.com/mouadrarhib/AgentOps/actions/runs/48579648123), December 10, 2026 UTC, at `ce8170ad30680ab571ea5a0cea1a03a16a03fb9f`.

| Area | Result | Measurement date and limits |
| --- | --- | --- |
| [Tests and coverage](testing-and-coverage.md) | 178/178 backend tests; 24/24 frontend tests in 9 files; lint and build passed. JaCoCo: 93.43% line, 78.35% branch, 94.62% instruction, 96.82% method. | Dec 10; combined backend coverage, not a correctness metric. |
| [Offline AI evaluation](ai-evaluation.md#offline-baseline) | 59/59 overall; 15/15 security; Hit Rate@3 100%, MRR 0.982. | Dec 10; scripted regression, not model quality. |
| [Controlled live evaluation](ai-evaluation.md#controlled-live-run) | 2/2; Hit Rate@3 100%, MRR 1.00; mean 12.11 s, P95 20.79 s; 4,633 reported OpenRouter tokens, 13 provider requests. | Historical artifact verified; exact date and commit unavailable. Two cases only. |
| [Security verification](security-verification.md) | Selected regression assertions passed across backend, offline evaluation and frontend. | Dec 10; not a penetration test or a completeness claim. |
| [CI/CD](ci-cd.md) | Validation, builds and Docker Hub publishing passed. | Dec 10; publishing is not runtime deployment. |
| [MCP and observability](mcp-observability.md) | MCP 5/5; actuator protection and metric-shape regression passed; Prometheus syntax passed. | Dec 10; no desktop-client or running-dashboard evidence. |
| [SonarQube](testing-and-coverage.md#sonarqube) | Unavailable: scan skipped in measured run. | Dec 10; no gate or server metrics verified. |

See [documentation validation](validation.md) for audit checks. No application behavior or quality thresholds changed.
