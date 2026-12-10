# ADR 007 — Deterministic CI, opt-in live AI evaluation

**Status:** Accepted — implemented. Commit `7883b3e` and the [evaluation guide](../ai-evaluation.md) record the offline/live split and grading rules. The alternative comparisons are retrospective.

## Context and problem

Provider routing, quotas and response variation make live API behavior unsuitable as the sole regression gate. Stub-only adapter tests would miss retrieval, authorization and approval behavior across real application paths.

## Decision

Use a versioned fictional dataset, scripted chat and deterministic embeddings for the default evaluation in CI. Exercise the backend, PostgreSQL and pgvector and compare comparable offline metrics with the checked-in baseline. Gate security scenario outcomes separately from aggregate scores. Run selected live cases manually with separate credentials, a disposable database, and request/token reservations.

## Alternatives considered (retrospective)

- Put live provider tests in the required CI path: more real provider coverage with credentials, cost, routing variation and outages in the merge gate.
- Use a model judge as the main grader: more flexible judgments but harder to reproduce or audit, with additional cost and disclosure.
- Test only isolated components: faster feedback, but less evidence about composed retrieval, tool and authorization behavior.

## Advantages and disadvantages

Offline failures are more reproducible and CI can operate without AI credentials. Fixed fixtures and text predicates have limited coverage and can reject good paraphrases or miss misleading assertions. A live sample provides route-specific evidence rather than a stable benchmark.

## Security and operational implications

Reports omit credentials, raw prompts and provider response bodies. Live budgets are evaluation-harness controls, not production traffic or billing limits. The suite provides regression evidence for its fixtures and does not establish general resistance to misuse.

## Consequences and reconsideration

Expand curated cases when permissions, tool schemas or providers change. Reconsider the grading strategy when predicate disagreement with human review, route variation, or dataset coverage makes current checks insufficient.

**Evidence:** [AgentEvaluationTests](../../src/test/java/com/AgentOps/evaluation/AgentEvaluationTests.java), [EvaluationGrader](../../src/test/java/com/AgentOps/evaluation/EvaluationGrader.java), [EvaluationBudget](../../src/test/java/com/AgentOps/evaluation/EvaluationBudget.java), [current v2 baseline](../../src/test/resources/evaluation/offline-baseline-v2.json), [CI workflow](../../.github/workflows/ci-cd.yml).
