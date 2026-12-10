# Engineering evidence

The latest successful `main` measurement inspected was [run 48618526585](https://github.com/mouadrarhib/AgentOps/actions/runs/48618526585), December 10, 2026 UTC, at `7b1358ff892555062e1a3d8a1dee9f2a7b622e42`. The results apply to that commit. [Visual showcase](../demo/showcase.md) captures are separate local demo observations.

| Area | Result | Measurement date and limits |
| --- | --- | --- |
| [Tests and coverage](testing-and-coverage.md) | 179/179 backend tests; 24/24 frontend tests in 9 files; lint and build passed. JaCoCo: 93.37% line, 78.15% branch, 94.66% instruction, 96.67% method. | Dec 10; combined backend coverage, not a correctness metric. |
| [Offline AI evaluation](ai-evaluation.md#offline-baseline) | v2: 67/67 overall; 15/15 security; 8/8 knowledge execution; Hit Rate@3 100%, MRR 0.984. | Dec 10; scripted regression, not model quality. |
| [Controlled live evaluation](ai-evaluation.md#controlled-live-run) | v1: 2/2; Hit Rate@3 100%, MRR 1.00; mean 12.11 s, P95 20.79 s; 4,633 reported OpenRouter tokens, 13 provider requests. | Historical artifact; exact date and commit unavailable. Two cases only. |
| [Live Northstar demo check](ai-evaluation.md#northstar-demo-policy-routing-and-segmentation) | Refund answer cited a matching passage; return-window question abstained at the unchanged threshold. | Dec 10 local observation on uploaded documents; no current live v2 suite result. |
| [Security verification](security-verification.md) | Selected regression assertions passed across backend, offline evaluation and frontend. | Dec 10; not a penetration test or a completeness claim. |
| [CI/CD](ci-cd.md) | Validation, builds and Docker Hub publishing passed. | Dec 10; publishing is not runtime deployment. |
| [MCP and observability](mcp-observability.md) | MCP 5/5; actuator protection and metric-shape regression passed; Prometheus syntax passed. | Dec 10; no desktop-client verification. Grafana demo captures are separate from CI. |
| [SonarQube](testing-and-coverage.md#sonarqube) | Unavailable: scan skipped in measured run. | Dec 10; no gate or server metrics verified. |

See [documentation validation](validation.md) for the link, image, and diagram checks.
