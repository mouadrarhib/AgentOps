# Testing and coverage

**Measurement:** December 10, 2026 UTC, `7b1358ff892555062e1a3d8a1dee9f2a7b622e42`. [CI job and frontend logs](https://github.com/mouadrarhib/AgentOps/actions/runs/48618526585/job/149410091480) · [Surefire XML](https://github.com/mouadrarhib/AgentOps/actions/runs/48618526585/artifacts/16440135377) · [JaCoCo XML and HTML](https://github.com/mouadrarhib/AgentOps/actions/runs/48618526585/artifacts/16440520568). See [retention and retrieval](ci-cd.md#retrieve-the-evidence).

Ubuntu 26.04.1 LTS runner, Temurin Java 25.0.5, compiler release 25, Node 24.22.3, npm 11.19.1, and PostgreSQL service `pgvector/pgvector:0.8.2-pg18-trixie`. Configuration: [POM](../../pom.xml), [wrapper](../../.mvn/wrapper/maven-wrapper.properties), [frontend scripts](../../frontend/package.json), [workflow](../../.github/workflows/ci-cd.yml).

| Suite scope | Total | Passed | Assertion failures | Errors | Skipped |
| --- | ---: | ---: | ---: | ---: | ---: |
| Backend Surefire (22 suites) | 179 | 179 | 0 | 0 | 0 |
| Full Spring context / integration (10 suites) | 91 | 91 | 0 | 0 | 0 |
| MVC slice (1 suite) | 14 | 14 | 0 | 0 | 0 |
| Other unit suites (11 suites) | 74 | 74 | 0 | 0 | 0 |
| Frontend Vitest (9 files) | 24 | 24 | 0 | 0 | 0 |

Backend groups are classified by source annotations and summed from Surefire XML. All 67 offline AI scenarios run within one Surefire test entry. ESLint and `tsc -b && vite build` completed in the same frontend step. No frontend coverage report was found.

| JaCoCo 0.8.15 project counter | Covered / total | Coverage |
| --- | ---: | ---: |
| Line | 1,647 / 1,764 | 93.37% |
| Branch | 751 / 961 | 78.15% |
| Instruction | 9,776 / 10,327 | 94.66% |
| Method | 406 / 420 | 96.67% |

`prepare-agent` instruments the Surefire execution and the Maven `verify` phase generates `target/site/jacoco/jacoco.xml`. The report combines unit, slice and integration execution; separate code coverage by suite type was not generated. Coverage records which code executed, not whether assertions are sufficient or behavior is correct. No JaCoCo threshold enforcement was observed in the POM.

The [earlier Phase 4 run](https://github.com/mouadrarhib/AgentOps/actions/runs/48579648123) at `ce8170a` recorded 178 backend tests and JaCoCo coverage of 93.43% line, 78.35% branch, 94.62% instruction, and 96.82% method. These are historical counters from an earlier source snapshot.

## Reproduce

Check out the measured SHA in a clean worktree. Use the CI environment above and a fresh disposable pgvector database; point `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USERNAME` and `DB_PASSWORD` at that database only, and set `DB_DDL_AUTO=create-drop`. The following are the workflow commands, not fresh local executions by this audit:

```sh
sh ./mvnw -B -ntp -Dagentops.eval.enabled=true -Dagentops.eval.mode=offline verify
(cd frontend && npm ci && npm test && npm run lint && npm run build)
```

For a focused backend run, use `sh ./mvnw -B -ntp -Dtest=McpIntegrationTests test` against the same disposable setup. A `test`-only invocation does not automatically produce the `verify`-phase coverage report.

## SonarQube

The POM configures Maven scanner 5.8.0.7211 and explicitly imports the JaCoCo XML above. CI invokes `sh ./mvnw -B -ntp sonar:sonar -Dsonar.qualitygate.wait=true` after coverage generation only on eligible `main` runs with a configured Sonar URL and token. The inspected run skipped the scanner; no accessible gate result or metrics were found. Local `.sonar/` context metadata is not a result. Coverage generation is verified; Sonar import, scanner execution and gate status are not.
