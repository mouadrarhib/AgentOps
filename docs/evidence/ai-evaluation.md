# AI evaluation evidence

## Offline baseline

The current [v2 CI report](https://github.com/mouadrarhib/AgentOps/actions/runs/48618526585/artifacts/16440635155) was inspected for [run 48618526585](ci-cd.md) on December 10, 2026 UTC at `7b1358ff892555062e1a3d8a1dee9f2a7b622e42`. The run matched the checked-in [v2 baseline](../../src/test/resources/evaluation/offline-baseline-v2.json) on scored checks.

| Metric | Current v2 CI | Historical v1 CI |
| --- | ---: | ---: |
| Scenarios passed | 67/67 | 59/59 |
| Failed / skipped | 0 / 0 | 0 / 0 |
| Security checks | 15/15 | 15/15 |
| Knowledge execution checks | 8/8 | Not graded |
| Retrieval Hit Rate@3 | 100% (32/32) | 100% (28/28) |
| Mean reciprocal rank | 0.984 (rounded) | 0.982 (rounded) |

The default `northstar-eval-v2` fingerprints the [v1 cases](../../src/test/resources/evaluation/scenarios-v1.json) and [v2 routing additions](../../src/test/resources/evaluation/scenarios-v2.json) in order: `058f6f129607a2f7908be77921446f18db408bce2106aa0053ca68c97743be49`. The eight additions check actual lookup counts, including zero for clarification and business-only turns. Offline uses `scripted-chat-v1` and `deterministic-embedding-v1` with 768 dimensions, cosine threshold 0.68, K=3 and a 512-token output cap. The change in MRR is across different case sets and does not establish a gain in live retrieval quality.

The [historical v1 CI report](https://github.com/mouadrarhib/AgentOps/actions/runs/48579648123/artifacts/16422275229) was measured on December 10, 2026 UTC at `ce8170ad30680ab571ea5a0cea1a03a16a03fb9f`. The [v1 baseline](../../src/test/resources/evaluation/offline-baseline-v1.json) is preserved. Use the [offline commands](../ai-evaluation.md#run-offline) for v2 or add `-Dagentops.eval.dataset=v1` to select the historical cases.

## Controlled live run

The [preserved historical v1 report](live-controlled-return-refund.json) is the reviewed original JSON (SHA-256 `b213e077017218001efa6ed0756c82e34a398615ea0545ad4d035c3da6720779`). It contains aggregate statistics, configuration, route identifiers and per-case check outcomes, with no credentials, account records, raw prompts or provider bodies. The report does not embed a timestamp or commit. Local file modification time (December 8, 2026 UTC) is not proof of execution date. Its dataset fingerprint matches v1 CI, but does not identify the live runner revision or environment.

| Metric | Historical report result |
| --- | ---: |
| Cases (`return-window`, `refund-timing`) | 2 passed, 0 failed, 0 skipped |
| Hit Rate@3 / MRR | 100% / 1.00 |
| Mean / P95 scenario latency | 12.11 s / 20.79 s |
| Provider requests | 13: 7 setup embeddings, 2 scenario embeddings, 4 chat |
| Provider-reported tokens | 4,633 OpenRouter chat tokens; embedding totals unavailable |

Only two v1 cases were selected. Chat used `openrouter/free`; observed routes were `nvidia/nemotron-3-ultra-550b-a55b:free` and `nvidia/nemotron-3.5-super-vl:free`. Embeddings used `gemini-embedding-001`. Global limits were 13 requests and 30,000 reserved/observed tokens. Reservations are not provider token measurements. No live provider calls were made for this refresh.

## Northstar demo policy routing and segmentation

This separate December 10, 2026 local observation used the running app to replace the existing Northstar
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

The [grader](../../src/test/java/com/AgentOps/evaluation/EvaluationGrader.java) checks labeled retrieval sources, required/forbidden answer facts, citation provenance and supporting quotes, expected abstention and, where applicable, tool arguments, authorization and persistent side effects. No judge model is used. Hit Rate@K and MRR apply only to retrieval-labeled cases; MRR uses the rank of the first relevant result. Scenario latency is endpoint-sequence wall time excluding fixture setup; P95 is nearest rank, so with two observations it is the slower observation. See the [evaluation guide](../ai-evaluation.md#reports-and-metrics) for metric definitions and [live commands](../ai-evaluation.md#run-live-manually). A current live v2 suite result is unavailable. The curated corpus, scripted offline routing, and variable free-tier model selection limit claims about live quality, security, and latency.
