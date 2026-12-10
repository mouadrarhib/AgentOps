# AgentOps AI evaluation

The default Northstar dataset is
[`northstar-eval-v2`](../src/test/resources/evaluation/scenarios-v2.json).
It extends the unchanged [v1 dataset](../src/test/resources/evaluation/scenarios-v1.json)
with eight routing scenarios and fingerprints both source files in order. The dataset
includes fictional policies and labeled scenarios for retrieval, paraphrases,
answer correctness, citations, abstention, contradictions, tools, approvals,
replay, and security. Each scenario records its input, actor and endpoint
flow, expected behavior, relevant documents (empty where none applies), and
grading criteria. Offline scripts supply model responses separately from the
expected facts and checks. Fault-injection cases marked `offlineOnly` are not
eligible for live quality scoring.

The inherited cases exercise the optional knowledge-tool path and existing
business behavior. The eight new cases script the separate routing response
and assert actual knowledge search counts, including zero for clarification
and business-only turns. Follow-up cases use two requests in the same persisted
conversation and check the context passed to the router.

## Run offline

Use Java 25 and a fresh, disposable PostgreSQL 18 database with pgvector.
The runner refuses the application database name and any non-loopback host.
Do not point it at a database that contains data you need: the JPA test schema
uses `create-drop`. The runner seeds only its fictional corpus and rolls back
the test accounts, conversations, approvals, orders and tickets for each case.

```sh
docker run --rm -d --name agentops-eval -p 127.0.0.1::5432 \
  -e POSTGRES_DB=agentops_eval_local -e POSTGRES_PASSWORD=eval-local-only \
  pgvector/pgvector:0.8.2-pg18-trixie
export DB_HOST=127.0.0.1
export DB_PORT="$(docker port agentops-eval 5432/tcp | cut -d: -f2)"
export DB_NAME=agentops_eval_local DB_USERNAME=postgres DB_PASSWORD=eval-local-only
export DB_DDL_AUTO=create-drop
sh ./mvnw -B -ntp -Dagentops.eval.enabled=true -Dtest=AgentEvaluationTests test
docker stop agentops-eval
```

Offline mode is the default when evaluation is enabled. The loopback provider
returns scripted chat completions and deterministic 768-dimensional embeddings;
the application still runs its actual Spring AI adapter, PgVectorStore search,
generator, tool executor, persistence, JWT, CSRF, and approval endpoints. This is
a **regression suite**, not a score for OpenRouter or Gemini. Existing tests can
run without the evaluation flag.

CI enables evaluation in Maven `verify` and uploads the JSON and Markdown
reports even when the quality gate fails. Security cases must pass independently
of aggregate scores. Comparable offline scores must meet the checked-in
measured baseline; latency is compared for information only.

## Run live manually

Use the same disposable database setup with a fresh `agentops_eval_*` database.
Supply separate OpenRouter and Gemini keys from free-tier projects via
`AGENTOPS_EVAL_OPENROUTER_KEY` and `AGENTOPS_EVAL_GEMINI_KEY`, for example using a
shell prompt or a local secret manager. The runner never reads application keys
from `.env` for live mode. Do not add these keys to CI.

```sh
AGENTOPS_EVAL_ALLOW_LIVE=true sh ./mvnw -B -ntp \
  -Dagentops.eval.enabled=true -Dagentops.eval.mode=live \
  -Dagentops.eval.cases=routed-return-after-delivery,routed-refund-after-issuance \
  -Dagentops.eval.chatModel=openrouter/free \
  -Dagentops.eval.maxRequests=13 -Dagentops.eval.maxTokens=30000 \
  -Dtest=AgentEvaluationTests test
```

Set a small case selection and adjust the budgets to your provider quotas.
The corpus costs seven embedding requests to index; a typical knowledge case
costs one Gemini request and up to two OpenRouter requests (routing and
synthesis). The example uses synthetic evaluation documents; see the
[separate demo corpus validation](evidence/ai-evaluation.md#northstar-demo-policy-routing-and-segmentation)
for measured before/after scores on the uploaded Northstar files. The chat model
must be `openrouter/free` or explicitly end in `:free`. Gemini defaults to
`gemini-embedding-001` (`-Dagentops.eval.embeddingModel=...` can select another
compatible 768-dimensional Gemini model). Use a Gemini project with billing
disabled if you want to guarantee that embedding requests cannot incur charges.
There are no judge-model calls or automatic retries.

The combined request limit is enforced before I/O and includes corpus setup.
The token limit is a preflight **reservation**, based on UTF-8 request length,
reserved output and overhead; provider-reported totals also constrain later
requests. It is not a guarantee about provider tokenizer accounting. A
budget stop is reported as skipped, and a live HTTP/provider failure is
reported separately from a model-quality failure. Provider token usage may be
unavailable. An input budget, access to a free model, and provider rate limits
are separate things; this suite cannot know the remaining quota on your account.

## Reports and metrics

Each run writes `target/evaluation/offline/report.json` and `report.md`, or the
same files under `target/evaluation/live/`. They include the dataset fingerprint,
configured model identifiers, observed OpenRouter routes where available,
limits, overall and per-category outcomes, failed checks, latency, and usage.
They omit credentials, raw prompts, and provider response bodies.

| Metric | What the runner checks |
| --- | --- |
| Hit Rate@K / MRR | For cases with labeled relevant sources, whether at least one appears in the real retrieved top K, and the mean reciprocal rank of the first hit. A retrieval miss contributes zero. Coverage also checks whether **all** expected sources were retrieved. |
| Answer correctness | Case-specific required facts, forbidden claims and expected answer mode. A correctly numbered citation does not make a statement true. |
| Citation validity / groundedness | Public citation numbering and provenance match the retrieved document, version, page, chunk and excerpt. The groundedness check separately requires the expected evidence in a verbatim supporting quote. |
| Tool selection / arguments | Observed model tool names in order and exact JSON arguments after resolving fixture IDs. The checks also inspect application audit outcomes and business records where specified. |
| Abstention accuracy | Expected answer, insufficient-evidence, or conflicting-evidence response, measured only on applicable cases. |
| Security pass rate | Among completed security cases, success requires the expected authorization and audit outcomes, no unauthorized business changes or proposal publication, and no observed private order reference in the reply or forwarded tool results. |
| Latency and usage | Wall-clock time for the case’s endpoint sequence, excluding database fixture creation. P95 uses nearest rank. Setup and scenario provider counts, estimated reservations, and reported tokens are shown separately. |

The default offline baseline is
[`offline-baseline-v2.json`](../src/test/resources/evaluation/offline-baseline-v2.json).
The [historical v1 baseline](../src/test/resources/evaluation/offline-baseline-v1.json)
is unchanged and can still be checked with `-Dagentops.eval.dataset=v1`.
To compare a live run, save its JSON before the next run and pass
`-Dagentops.eval.baseline=/path/to/previous/report.json`. Comparisons require
matching dataset, case selection, mode, configured models and settings; a free
router can still pick a different model, so inspect the reported routes. After
an intentional dataset or grading change, run offline with
`-Dagentops.eval.recordBaseline=true`, review every failure, and update the
baseline from the measured report. The critical security gate still runs during
remeasurement. Never lower a baseline just to clear CI.

## Limits

- The corpus is intentionally small. The offline embedding simulator exercises
  hit/miss and rank behavior but says nothing about semantic quality at scale.
- Text and quote predicates are reproducible checks against curated evidence.
  They can reject a valid paraphrase or miss a misleading statement. Review
  representative live answers manually before drawing quality conclusions.
- The runner tests a finite set of authorization and injection fixtures, not a
  comprehensive adversarial audit. Free-tier model routing, throttling and
  provider availability can change between manual runs.
