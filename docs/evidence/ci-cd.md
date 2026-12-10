# CI/CD evidence

The [workflow](../../.github/workflows/ci-cd.yml) was inspected against the [December 10, 2026 push run](https://github.com/mouadrarhib/AgentOps/actions/runs/48579648123) for `ce8170ad30680ab571ea5a0cea1a03a16a03fb9f`. Both [validation](https://github.com/mouadrarhib/AgentOps/actions/runs/48579648123/job/149269540066) and [publishing](https://github.com/mouadrarhib/AgentOps/actions/runs/48579648123/job/149272531460) succeeded. The [December 9 run](https://github.com/mouadrarhib/AgentOps/actions/runs/48370686201) for `cc1d8ace3f7d32f559186c0bd7e338d6b8675bdb` also records success for both jobs; the detailed metrics below are from December 10 only.

| Check | December 10 evidence |
| --- | --- |
| Backend and PostgreSQL/pgvector | Service initialization passed; Maven `verify` passed against the pgvector PostgreSQL service; integration XML and offline evaluation exercise persistence and vector retrieval. |
| Offline AI and JaCoCo | Both report artifacts downloaded and inspected, as was Surefire XML. Upload step success alone would not prove files existed. |
| Frontend | `npm ci`, Vitest, ESLint and production build completed; counts in [testing report](testing-and-coverage.md). |
| Compose and monitoring config | Default and observability-profile `docker compose config --quiet`, MCP toggle/loopback assertion, `promtool check config`, and Grafana dashboard JSON parsing passed. |
| Images | pgvector database image and application validation image built; CD push logs record both `latest` and `sha-ce8170ad30680ab571ea5a0cea1a03a16a03fb9f` at manifest digest `sha256:5f800968533f463f988ea68f180570320e486cb277ee9c2e3114b5e5cad9a2f5`. Registry publication is not runtime deployment or a smoke test. |
| SonarQube | Skipped in both inspected runs; no quality gate asserted. |

## Retrieve the evidence

```sh
gh run view 48579648123 --repo mouadrarhib/AgentOps --json jobs
gh run view 48579648123 --repo mouadrarhib/AgentOps --log
gh run download 48579648123 --repo mouadrarhib/AgentOps \
  -n test-reports -n jacoco-coverage -n ai-evaluation-offline -D /path/to/evidence
```

Artifacts may require repository access. [Surefire](https://github.com/mouadrarhib/AgentOps/actions/runs/48579648123/artifacts/16422335337) and [JaCoCo](https://github.com/mouadrarhib/AgentOps/actions/runs/48579648123/artifacts/16421935907) were scheduled to expire December 17, 2026 UTC; [offline evaluation](https://github.com/mouadrarhib/AgentOps/actions/runs/48579648123/artifacts/16422275229) December 24, 2026 UTC. If expired, use the pinned SHA and [reproduction commands](testing-and-coverage.md#reproduce) rather than substituting an unpinned local report.
