# CI/CD evidence

The [workflow](../../.github/workflows/ci-cd.yml) was inspected against the [latest successful `main` push run](https://github.com/mouadrarhib/AgentOps/actions/runs/48618526585), December 10, 2026 UTC, for `7b1358ff892555062e1a3d8a1dee9f2a7b622e42`. Both [validation](https://github.com/mouadrarhib/AgentOps/actions/runs/48618526585/job/149410091480) and [publishing](https://github.com/mouadrarhib/AgentOps/actions/runs/48618526585/job/149412464645) succeeded. This commit includes the policy routing and ingestion changes; their [original push run](https://github.com/mouadrarhib/AgentOps/actions/runs/48613472100) was cancelled.

| Check | December 10 evidence |
| --- | --- |
| Backend and PostgreSQL/pgvector | Service initialization passed; Maven `verify` passed against the pgvector PostgreSQL service; integration XML and offline evaluation exercise persistence and vector retrieval. |
| Offline AI and JaCoCo | Both report artifacts downloaded and inspected, as was Surefire XML. Upload step success alone would not prove files existed. |
| Frontend | `npm ci`, Vitest, ESLint and production build completed; counts in [testing report](testing-and-coverage.md). |
| Compose and monitoring config | Default and observability-profile `docker compose config --quiet`, MCP toggle/loopback assertion, `promtool check config`, and Grafana dashboard JSON parsing passed. |
| Images | pgvector database image and application validation image built; CD push logs record both `latest` and `sha-7b1358ff892555062e1a3d8a1dee9f2a7b622e42` at manifest digest `sha256:c304c9962c801710fc6fe5df9c66e405f376e15c28df54caf5e2d5efd5e0456b`. Registry publication does not establish runtime deployment or a smoke test. |
| SonarQube | Skipped; no quality gate asserted. |

## Retrieve the evidence

```sh
gh run view 48618526585 --repo mouadrarhib/AgentOps --json jobs
gh run view 48618526585 --repo mouadrarhib/AgentOps --log
gh run download 48618526585 --repo mouadrarhib/AgentOps \
  -n test-reports -n jacoco-coverage -n ai-evaluation-offline -D /path/to/evidence
```

Artifacts may require repository access. [Surefire](https://github.com/mouadrarhib/AgentOps/actions/runs/48618526585/artifacts/16440135377) and [JaCoCo](https://github.com/mouadrarhib/AgentOps/actions/runs/48618526585/artifacts/16440520568) were scheduled to expire December 17, 2026 UTC; [offline evaluation](https://github.com/mouadrarhib/AgentOps/actions/runs/48618526585/artifacts/16440635155) December 24, 2026 UTC. If expired, use the pinned SHA and [reproduction commands](testing-and-coverage.md#reproduce).
