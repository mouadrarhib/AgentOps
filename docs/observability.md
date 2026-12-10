# Local observability

AgentOps records metrics in Micrometer and exports them through Spring Boot Actuator. Prometheus scrapes `backend:8080/actuator/prometheus` every 15 seconds on the Compose network. Grafana uses a provisioned Prometheus data source and loads four dashboards into the **AgentOps** folder:

- **Application and JVM**: scrape availability, HTTP request rate and 5xx share, P95 by route template, memory, CPU, GC and HikariCP.
- **AI Provider**: chat request rate, failure categories, latency, assistant turn latency and provider-reported tokens.
- **RAG and Retrieval**: embedding and pgvector latency and throughput, passage counts, similarity distribution and answer outcomes.
- **Tools and Human Approval**: selection and execution rates, latency, denials, committed decisions, execution failures and repeated confirmations.

## Start locally

Use the existing `.env` with `DB_PASSWORD` and `JWT_SECRET`. Generate two different random values (`openssl rand -hex 32` for each) and set `OBSERVABILITY_PASSWORD` and `GRAFANA_ADMIN_PASSWORD` in `.env`. The scrape password must be at least 32 characters; Grafana requires at least 16.

```sh
docker compose --profile observability config --quiet
docker compose --profile observability up --build -d
```

Open [http://127.0.0.1:3000](http://127.0.0.1:3000) and sign in as `admin` using the Grafana password. `GRAFANA_PORT` overrides the default host port. Set the password before the first start; a persisted Grafana installation retains the password in its database, so change it through Grafana when rotating it. Prometheus has no host port. The backend and Grafana host ports bind to loopback, and Grafana requires sign-in.

```sh
# curl prompts for OBSERVABILITY_PASSWORD. Use BACKEND_PORT if changed.
curl --fail --user agentops-monitor http://127.0.0.1:8080/actuator/health
curl --fail --user agentops-monitor http://127.0.0.1:8080/actuator/prometheus

# Stop monitoring while leaving the backend and PostgreSQL running.
docker compose --profile observability stop grafana prometheus
```

Normal `docker compose up -d` does not start monitoring containers. The existing database volume is reused. Prometheus retention is capped by seven days or the configured 1 GB TSDB size limit, whichever is reached first. Grafana and Prometheus have separate named volumes. No monitoring account or paid service is required. Normal AI provider settings and quotas still apply when exercising chat or knowledge features; monitoring itself makes no provider calls.

## Endpoints and data

`/actuator/health` returns aggregate application health, including database health, without component details. `/actuator/prometheus` exposes the scrape. Both require the same dedicated HTTP Basic credential (`agentops-monitor`). If the password is unset, neither endpoint accepts credentials. Application JWTs and cookies do not authorize Actuator requests, and the monitoring credential does not authorize API requests. The existing `/health` liveness route is unchanged. The Compose setup is for local development and uses HTTP; Docker administrators can inspect the local container environment.

Application metrics use Spring Boot's HTTP server, JVM, process, system and datasource binders. HTTP uses MVC route templates or framework fallback values; nonstandard HTTP methods are grouped as `OTHER`. Chat, embeddings and pgvector are manually configured and do not use the application observation registry. AgentOps times their call boundaries directly, so it emits one timing event per operation rather than also enabling Spring AI provider timers or content handlers. Tools are dispatched by AgentOps; unregistered names collapse to `unknown`.

No custom metric carries a prompt, response, passage, document/customer/conversation identifier, tool arguments, provider model string, raw error message or credential. Custom tags are fixed outcome and purpose values, token types and registered tool names.

## Metric definitions

Micrometer timer names below export to Prometheus as `<name>_seconds_count`, `_sum`, and `_bucket` (dots become underscores). Counters use `_total`. RAG distribution summaries expose `_count`, `_sum` and `_bucket`. Use `_count` for timer throughput and bucket rates with `histogram_quantile` for P95.

| Micrometer meter | Type | Labels and meaning |
| --- | --- | --- |
| `http.server.requests` | Timer | Spring MVC request duration, with method, status, outcome and route template. The dashboard filters Actuator route templates out of API rates. |
| `jvm.memory.*`, `jvm.gc.*`, `process.cpu.*`, `system.cpu.*`, `jdbc.connections.*`, `hikaricp.connections.*` | Boot binders | JVM memory and GC, CPU utilization, and pool sizing, usage, waiters and timeouts. |
| `agentops.ai.request` | Timer | One configured chat adapter attempt. `purpose`: `policy_routing`, `tool_selection` when tools were offered, `reply` for a normal tool-free reply, or `rag_generation`. `outcome`: `success`, `failure`, `timeout` or `rate_limited`. Success includes adapter response validation; the router's JSON decision is validated after the adapter returns. HTTP 429 is counted separately from other failures. |
| `agentops.ai.tokens` | Counter | Provider-reported `input`, `output`, or `total` tokens, by `purpose`. A response with no usage adds nothing. `total` is a separate series; don't add it to input and output. |
| `agentops.assistant.response` | Timer | `success` or `failure` for an assistant chat turn, including context, provider rounds, tool work, optional RAG and persistence inside the service. |
| `agentops.tool.selection` | Counter | Validated model tool calls by `tool`, including selections the orchestrator declines to execute. The selection round duration is `agentops.ai.request{purpose="tool_selection"}`. |
| `agentops.tool.execution` | Timer | Tool dispatch and audit duration by `tool` and `outcome`: `success`, `failure`, or `denied`. A successful write tool prepares a proposal. |
| `agentops.rag.embedding` | Timer | Validated embedding call by `purpose` (`query` or `ingest`) and `outcome` (`success` or `failure`). One ingestion batch is one call. |
| `agentops.rag.retrieval` | Timer | pgvector similarity search using a precomputed vector, independently of embedding and the index-presence check; `outcome`: `success` or `failure`. |
| `agentops.rag.results` | Counter | Completed search outcome: `matched`, `empty`, `no_index`, or `below_minimum`. The last three return no passages to generation. Failed embedding or SQL calls are visible in their timers. |
| `agentops.rag.passages`, `agentops.rag.similarity` | Distribution summaries | Passages returned by pgvector before the minimum-match check (zero for `no_index`); one finite pgvector similarity score per retrieved passage when available. |
| `agentops.rag.answers` | Counter | `generated`, `abstained` (including insufficient or conflicting evidence), or `extractive_fallback`. |
| `agentops.rag.invalid.citations` | Counter | One rejected citation set per generated response with invalid references, such as missing, invented or duplicate references or quotes that fail verification. This is a subset of fallbacks; provider failures and malformed JSON can cause fallbacks independently. |
| `agentops.approval.events` | Counter | Committed `proposed`, `approved`, `rejected`, or `expired` transitions. `execution_failure` counts an attempted approval mutation whose transaction did not commit; `repeated_confirmation` counts an authorized confirmation of an already decided approval. |
| `agentops.approval.expired` | Gauge | Retained proposals past their deadline, including those with a stored `EXPIRED` status and those still pending in storage. The scrape runs one aggregate query; deletions may decrease this value, and a database error yields `NaN`. |
| `agentops.mcp.request` | Timer | Enabled MCP HTTP requests, including handshake, discovery, notification, and authorization failures; labels are `method` (`GET`, `POST`, `OTHER`) and HTTP `status`. HTTP 200 can contain an MCP tool error. |
| `agentops.mcp.tool` | Timer | Registered MCP tool invocations by `tool` and `outcome` (`success`, `failure`, `denied`, `invalid_arguments`). They do not increment the assistant's tool meters. Unknown tool names are rejected at the protocol layer, never used as labels. |
| `agentops.mcp.authorization.failures` | Counter | HTTP 401/403 for the MCP endpoint (`layer=http`) or tool-level denied/missing resources (`layer=tool`). Resource existence is intentionally not distinguished. |

## Verification and limits

The backend tests exercise endpoint authentication, scrape content, provider timeout and rate-limit classification, token reporting, RAG results, concurrent confirmations and transaction rollback. CI also validates both Compose modes, runs `promtool check config`, parses dashboard JSON, and builds the images. See the [observability evidence](evidence/mcp-observability.md#observability) and [local dashboard captures](demo/showcase.md#5-grafana-dashboards).

Metrics are process-local until scraped. Newly created series and sparse local traffic may need several scrapes before rates or P95 appear. Histogram quantiles are estimates; token totals are limited to usage the provider returns. These dashboards measure runtime behavior, not retrieval relevance or answer correctness. They provide no historical backfill, live provider benchmarks, alerting or distributed tracing.
