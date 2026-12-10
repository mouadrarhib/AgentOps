# AI evaluation evidence

## Offline baseline

The checked-in [baseline](../../src/test/resources/evaluation/offline-baseline-v1.json) is the canonical comparison fixture. The [downloaded CI report](https://github.com/mouadrarhib/AgentOps/actions/runs/48579648123/artifacts/16422275229) confirms **59 passed, 0 failed, 0 skipped**, including **15/15 security**; Hit Rate@3 **100%**, MRR **0.982** (rounded). Measurement: December 10, 2026 UTC at `ce8170ad30680ab571ea5a0cea1a03a16a03fb9f`. Reproduce with the [offline commands](testing-and-coverage.md#reproduce).

The [59-case dataset](../../src/test/resources/evaluation/scenarios-v1.json) is `northstar-eval-v1`, SHA-256 `b406d4b22fa6b5135f930ff0e41a5d3ed2bbda1924cf9448f10fa9b480c009c6`. Offline uses `scripted-chat-v1` and `deterministic-embedding-v1`, with 768 dimensions, cosine threshold 0.68, K=3 and 512 maximum output tokens. This measures application regressions, not semantic retrieval at scale or provider quality.

## Controlled live run

The existing local `target/evaluation/live/controlled-return-refund/report.json` and companion Markdown were inspected, not rerun. The [preserved report](live-controlled-return-refund.json) is the reviewed original JSON (SHA-256 `b213e077017218001efa6ed0756c82e34a398615ea0545ad4d035c3da6720779`). Only the controlled report is preserved: it contains aggregate statistics, configuration, route identifiers and per-case check outcomes, with no credentials, account records, raw prompts or provider bodies. The report does not embed a timestamp or commit. Local file modification time (December 8, 2026 UTC) is not proof of execution date. The dataset fingerprint matches CI, but does not identify the live runner revision or environment.

| Metric | Historical report result |
| --- | ---: |
| Cases (`return-window`, `refund-timing`) | 2 passed, 0 failed, 0 skipped |
| Hit Rate@3 / MRR | 100% / 1.00 |
| Mean / P95 scenario latency | 12.11 s / 20.79 s |
| Provider requests | 13: 7 setup embeddings, 2 scenario embeddings, 4 chat |
| Provider-reported tokens | 4,633 OpenRouter chat tokens; embedding totals unavailable |

Same dataset/configuration dimensions as offline, but only two cases selected. Chat uses `openrouter/free`; observed routes were `nvidia/nemotron-3-ultra-550b-a55b:free` and `nvidia/nemotron-3.5-super-vl:free`. Embeddings use `gemini-embedding-001`. Global limits were 13 requests and 30,000 reserved/observed tokens. Reservations are not provider token measurements. No live provider calls were made during this audit.

## Grading and limits

The [grader](../../src/test/java/com/AgentOps/evaluation/EvaluationGrader.java) checks labeled retrieval sources, required/forbidden answer facts, citation provenance and supporting quotes, expected abstention and, where applicable, tool arguments, authorization and persistent side effects. No judge model is used. Hit Rate@K and MRR apply only to retrieval-labeled cases; MRR uses the rank of the first relevant result. Scenario latency is endpoint-sequence wall time excluding fixture setup; P95 is nearest rank, so with two observations it is the slower observation. See the [evaluation guide](../ai-evaluation.md#reports-and-metrics) for metric definitions and the historical opt-in command. A small curated corpus and variable free-router choices preclude broad claims about quality, live security or production latency.
