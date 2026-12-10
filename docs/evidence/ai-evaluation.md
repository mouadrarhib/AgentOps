# AI evaluation evidence

## Offline baseline

The unchanged [v1 baseline](../../src/test/resources/evaluation/offline-baseline-v1.json) records **59 passed, 0 failed, 0 skipped**, including **15/15 security**; Hit Rate@3 **100%**, MRR **0.982** (rounded). The [historical CI report](https://github.com/mouadrarhib/AgentOps/actions/runs/48579648123/artifacts/16422275229) was measured December 10, 2026 UTC at `ce8170ad30680ab571ea5a0cea1a03a16a03fb9f`. Reproduce with the [offline commands](../ai-evaluation.md#run-offline) and `-Dagentops.eval.dataset=v1`.

The [59-case dataset](../../src/test/resources/evaluation/scenarios-v1.json) is `northstar-eval-v1`, SHA-256 `b406d4b22fa6b5135f930ff0e41a5d3ed2bbda1924cf9448f10fa9b480c009c6`. Offline uses `scripted-chat-v1` and `deterministic-embedding-v1`, with 768 dimensions, cosine threshold 0.68, K=3 and 512 maximum output tokens. This measures application regressions, not semantic retrieval at scale or provider quality.

The December 10 local baseline checks passed for both v1 (**59/59**) and
[`northstar-eval-v2`](../../src/test/resources/evaluation/offline-baseline-v2.json)
(**67/67**, **15/15 security**, Hit Rate@3 **100%**, MRR **0.984**).
V2 adds checks for actual knowledge invocations across eight scenarios. The
focused Maven run also passed **94 tests** including the existing integration
classes, extraction, demo seed and offline evaluation.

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

## Northstar demo policy routing and segmentation

December 10, 2026: the running app code replaced only the existing Northstar
demo `returns-and-exchanges.md` document through `KnowledgeService`, preserving
its ID, source (`Northstar Outfitters demo handbook`) and category (`Returns`).
The replacement went from version 1 (one mixed chunk) to version 2 (three
focused chunks). `delivery-faq.md` remained at v1. The validation session and
chat turns were rolled back. The original saved citation snapshots were
unaffected.

The first turn asked the exact return-window question. The second asked the
exact refund-processing question in the same conversation. Each turn used
one backend `search_knowledge` execution. The router kept both queries verbatim.
For the before/after comparison, each single live Gemini query vector was scored
by cosine against the actual stored v1 and v2 passage vectors, including the
unchanged FAQ. This replays retrieval scores for v1 without rerunning its old
chat behavior or paying for a second query embedding.

| Stored passage | Return after delivery | Refund after issuance |
| --- | ---: | ---: |
| Policy v1 chunk 1: mixed returns, exchanges and refunds | 0.619707 | 0.590339 |
| Policy v2 chunk 1: standard return window | 0.624429 | 0.500627 |
| Policy v2 chunk 2: size exchanges | 0.597270 | 0.514734 |
| Policy v2 chunk 3: refund processing | 0.556884 | **0.698945** |
| Delivery FAQ v1 chunk 1 | 0.573128 | 0.483940 |

At the unchanged **0.68** threshold the return turn retrieved no passages.
It correctly abstained under the evidence requirement and did not give the
expected 21-calendar-day answer. No citation was emitted. The refund turn
retrieved only policy v2 chunk 3:

> ## Northstar Outfitters refund processing Once Northstar approves a returned item, it issues the refund to the original payment method. Banks may take five to ten business days to post the refund after it is issued.

It answered “Banks may take five to ten business days to post the refund
after it is issued. [1]” correctly. Citation `[1]` matched the retrieved
document ID, source, category, version and chunk, and its supporting quote
was a verbatim sentence from that passage.

The run used **6 provider requests** under a combined cap of 7 requests and
20,000 reserved tokens: one Gemini `gemini-embedding-001` batch to replace
the policy, two Gemini query requests, two OpenRouter routing requests, and
one OpenRouter synthesis request. There were no retries or provider errors.
OpenRouter reported 1,083 tokens across the two free routes named above;
Gemini token usage was unavailable. Context-dependent paraphrasing, combined
questions, ambiguity and business-only turns were exercised offline. This live
run used an explicit refund question, and the preceding return turn abstained.

## Grading and limits

The [grader](../../src/test/java/com/AgentOps/evaluation/EvaluationGrader.java) checks labeled retrieval sources, required/forbidden answer facts, citation provenance and supporting quotes, expected abstention and, where applicable, tool arguments, authorization and persistent side effects. No judge model is used. Hit Rate@K and MRR apply only to retrieval-labeled cases; MRR uses the rank of the first relevant result. Scenario latency is endpoint-sequence wall time excluding fixture setup; P95 is nearest rank, so with two observations it is the slower observation. See the [evaluation guide](../ai-evaluation.md#reports-and-metrics) for metric definitions and the historical opt-in command. A small curated corpus and variable free-router choices preclude broad claims about quality, live security or production latency.
