# Testing and coverage

**Measurement:** December 10, 2026 UTC, `ce8170ad30680ab571ea5a0cea1a03a16a03fb9f`. [CI job and frontend logs](https://github.com/mouadrarhib/AgentOps/actions/runs/48579648123/job/149269540066) · [Surefire XML](https://github.com/mouadrarhib/AgentOps/actions/runs/48579648123/artifacts/16422335337) · [JaCoCo XML and HTML](https://github.com/mouadrarhib/AgentOps/actions/runs/48579648123/artifacts/16421935907). See [retention and retrieval](ci-cd.md#retrieve-the-evidence).

Ubuntu 26.04.1 LTS runner, Temurin Java 25.0.5 family, compiler release 25, Maven wrapper 3.10.0, Spring Boot 4.2.0 / Spring MVC 7.1.0, JUnit with Mockito in unit tests, springdoc MVC UI 3.0.8. Node 24.23.0 and npm 11.21.3; PostgreSQL service `pgvector/pgvector:0.8.2-pg18-trixie`. Configuration: [POM](../../pom.xml), [wrapper](../../.mvn/wrapper/maven-wrapper.properties), [frontend scripts](../../frontend/package.json), [workflow](../../.github/workflows/ci-cd.yml).

| Suite scope | Total | Passed | Assertion failures | Errors | Skipped |
| --- | ---: | ---: | ---: | ---: | ---: |
| Backend Surefire (22 suites) | 178 | 178 | 0 | 0 | 0 |
| Full Spring context / integration (10 suites) | 91 | 91 | 0 | 0 | 0 |
| MVC slice (1 suite) | 14 | 14 | 0 | 0 | 0 |
| Other unit suites (11 suites) | 73 | 73 | 0 | 0 | 0 |
| Frontend Vitest (9 files) | 24 | 24 | 0 | 0 | 0 |

Backend groups are classified by source annotations and summed from Surefire XML, not separate pipeline executions. The 59 offline AI scenarios are assertions within one evaluation test entry, not 59 additional JUnit tests. ESLint and `tsc -b && vite build` completed in the same frontend step. No frontend coverage report was found.

| JaCoCo 0.8.15 project counter | Covered / total | Coverage |
| --- | ---: | ---: |
| Line | 1,564 / 1,674 | 93.43% |
| Branch | 695 / 887 | 78.35% |
| Instruction | 9,278 / 9,806 | 94.62% |
| Method | 396 / 409 | 96.82% |

`prepare-agent` instruments the Surefire execution and the Maven `verify` phase generates `target/site/jacoco/jacoco.xml`. The report combines unit, slice and integration execution; separate code coverage by suite type was not generated. Coverage records which code executed, not whether assertions are sufficient or behavior is correct. No JaCoCo threshold enforcement was observed in the POM.

## Reproduce

Check out the measured SHA in a clean worktree. Use the CI environment above and a fresh disposable pgvector database; point `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USERNAME` and `DB_PASSWORD` at that database only, and set `DB_DDL_AUTO=create-drop`. The following are the workflow commands, not fresh local executions by this audit:

```sh
sh ./mvnw -B -ntp -Dagentops.eval.enabled=true -Dagentops.eval.mode=offline verify
(cd frontend && npm ci && npm test && npm run lint && npm run build)
```

For a focused backend run, use `sh ./mvnw -B -ntp -Dtest=McpIntegrationTests test` against the same disposable setup. A `test`-only invocation does not automatically produce the `verify`-phase coverage report.

## SonarQube

The POM configures Maven scanner 5.8.0.7211 and explicitly imports the JaCoCo XML above. CI invokes `sh ./mvnw -B -ntp sonar:sonar -Dsonar.qualitygate.wait=true` after coverage generation only on eligible `main` runs with a configured Sonar URL and token. The inspected run skipped the scanner; no accessible gate result or metrics were found. Local `.sonar/` context metadata is not a result. Coverage generation is verified; Sonar import, scanner execution and gate status are not.
