<div align="center">

<img src="docs/assets/readme/hero.svg" alt="AgentOps: AI-assisted support, grounded in your backend" width="100%">

<h1>AgentOps</h1>

<p><strong>An AI-assisted support workspace for orders, tickets, and company policies.</strong></p>

<p>
  <a href="https://github.com/mouadrarhib/AgentOps/actions/workflows/ci-cd.yml"><img src="https://github.com/mouadrarhib/AgentOps/actions/workflows/ci-cd.yml/badge.svg?branch=main" alt="CI/CD status on main"></a>
  <img src="https://img.shields.io/badge/Java-25-5274EF?style=flat-square" alt="Java 25">
  <img src="https://img.shields.io/badge/Spring%20Boot-4.2.0-5274EF?style=flat-square" alt="Spring Boot 4.2.0">
  <img src="https://img.shields.io/badge/Spring%20AI-2.1.0-5274EF?style=flat-square" alt="Spring AI 2.1.0">
  <img src="https://img.shields.io/badge/React-19%20%2B%20TypeScript-5274EF?style=flat-square" alt="React 19 and TypeScript">
  <img src="https://img.shields.io/badge/PostgreSQL-18%20%2B%20pgvector-5274EF?style=flat-square" alt="PostgreSQL 18 and pgvector">
  <img src="https://img.shields.io/badge/Local%20stack-Docker%20Compose-5274EF?style=flat-square" alt="Docker Compose local stack">
</p>

<p><a href="#visual-showcase">Showcase</a> · <a href="#system-architecture">Architecture</a> · <a href="#how-the-agent-works">Agent workflow</a> · <a href="#ai-evaluation">Evaluation</a> · <a href="#getting-started">Run locally</a> · <a href="#api-overview">API</a> · <a href="#documentation">Docs</a></p>

</div>

## What is AgentOps?

Support questions often span account records and written policies: “Where is my order?”, “Can I return it?”, or “Can you open a ticket?” AgentOps brings those tasks into one React workspace. Customers can view their own orders and tickets. Support staff can triage tickets, and administrators can publish policy documents for the assistant to cite.

**The central engineering decision:** the model proposes tool calls; the Spring Boot backend authorizes and executes them. The same business services serve the REST API and the assistant, and AI-proposed ticket changes require an explicit user decision.

| Capability | Implementation |
| --- | --- |
| Account-aware assistance | Role-specific tools read authorized records and audit each execution. |
| Policy answers with evidence | Optional retrieval-augmented generation (RAG) verifies source IDs and supporting quotes before storing citation snapshots. |
| Human approval | Persisted proposals, transactional confirmation, and replay-safe decisions per approval ID. |
| Identity and access | Session-backed JWTs, rotating refresh tokens, cookie CSRF protection, role-based access control (RBAC), and record ownership checks. |
| Evaluation and operations | Deterministic CI scenarios, opt-in live evaluation, and local Prometheus/Grafana dashboards. |
| Client integration | An optional authenticated, read-only Model Context Protocol (MCP) endpoint for local clients. |

## Visual showcase

Five views from the fictional Northstar Outfitters demo. The [complete walkthrough](docs/demo/showcase.md) includes all 15 captures, from sign-in to ticket execution and Grafana.

| Customer workspace | AI answer with verified citation |
| --- | --- |
| ![Customer overview with recent orders and support tickets](docs/assets/screenshots/customer-dashboard.png) | ![Refund answer with its policy source and supporting quote expanded](docs/assets/screenshots/rag-citations.png) |
| **Human approval** | **Administrator knowledge base** |
| ![Pending ticket proposal with Confirm and Reject controls](docs/assets/screenshots/human-approval.png) | ![Administrator view of indexed policies and the upload form](docs/assets/screenshots/admin-knowledge-base.png) |
| **Staff ticket queue** | |
| ![Staff ticket list with triage filters and status badges](docs/assets/screenshots/staff-ticket-management.png) | |

## System architecture

![AgentOps architecture: local React and MCP clients connect through Spring Security to Spring Boot; PostgreSQL handles persistence and vector search; Prometheus and Grafana monitor the backend; OpenRouter and Gemini are external providers.](docs/assets/readme/architecture.svg)

The React 19, TypeScript, and Vite frontend in [`frontend/`](frontend/) runs separately during local development. Docker Compose runs the Java 25 / Spring Boot 4.2 backend and PostgreSQL 18 with pgvector, with an optional observability profile. Spring AI 2.1 adapts the backend to the configured chat endpoint and, when knowledge is enabled, to Gemini embeddings and `PgVectorStore`. OpenRouter chat and Gemini embedding requests leave the local environment. MCP clients connect to Spring Boot directly and use a separate read-only tool allowlist.

## How the agent works

![Agent workflow: authenticate, classify the turn without tools, then dispatch general chat tools or retrieve policy evidence before persisting the reply.](docs/assets/readme/agent-workflow.svg)

1. `POST /agent/chat` authenticates the caller, records the user message, and loads recent history from the caller’s conversation.
2. A tool-free routing call classifies the turn as general, policy, or needing clarification. Java validates the decision before dispatch. A policy route triggers backend-controlled retrieval; a clarification ends the turn without tools.
3. On the general path, the provider receives context and role-appropriate function schemas. `AgentToolExecutor` validates and audits requests, and business services enforce permissions. Authorized read results can go back to the model; write tools stage a proposal. The knowledge search tool, when enabled, can still redirect the turn to the separate answer path.
4. The backend saves the assistant reply and any citations or published proposals. The orchestration bounds provider time, output size, tool rounds, and call count. Tool protocol messages are transient; user and assistant messages form the conversation history.

See the [routing and tool dispatch diagrams](docs/architecture/agent-orchestration.md#2-policy-routing-and-bounded-tool-calling).

### Agent tools and permissions

![Permission matrix for customer and staff chat tools, including optional knowledge search and ticket actions that require confirmation.](docs/assets/readme/tools-permissions.svg)

`get_order`, `list_orders`, `get_ticket`, and `list_tickets` return records visible to the caller. `create_ticket` proposes a ticket for an authorized order; `update_ticket` is restricted to `SUPPORT` and `ADMIN`. When enabled, `search_knowledge` searches the policy library shared by authenticated users. Chat permissions are enforced in Java even if a model requests a tool that was withheld from its schema.

### Human approval and persistent idempotency

Ticket writes proposed by chat appear as server-owned confirmation cards that show the target and requested changes. The conversation owner can confirm or reject them within 15 minutes of publication. Reopening the conversation restores the cards. If the chat request fails before the reply is committed, no proposals are published. Identical proposals in a completed turn share one card.

On confirmation, Java checks ownership and rechecks the caller’s permissions through the ticket service. A PostgreSQL row lock serializes decisions for the same approval ID. The ticket mutation and stored outcome commit in one transaction, so a retry returns the recorded decision and ticket ID without executing the write again. The idempotency scope is the approval ID; a later turn can create a separate proposal. Authorized direct REST ticket writes use the normal ticket service without this chat approval step.

### Generative RAG with validated citations

1. An administrator uploads a text-based PDF or Markdown file. The backend splits PDFs by page and Markdown at section headings outside code fences, requests 768-dimensional Gemini embeddings, and stores versioned chunks in PostgreSQL with pgvector.
2. The router can resolve a follow-up into up to three standalone policy questions. The backend runs `search_knowledge` for those topics within its tool-call budget and applies the configured cosine thresholds. If any topic yields no usable passages, it abstains.
3. A separate, tool-free chat call receives the standalone questions and retrieved passages, without conversation history or business records. The model can return claims with source IDs and quotes or report insufficient or conflicting evidence.
4. The backend checks that cited IDs were retrieved and that every supporting quote occurs in the cited passage. It numbers and persists citation snapshots with the answer. Invalid output or provider failure during synthesis falls back to sourced excerpts; insufficient retrieval skips generation. A knowledge turn cannot publish ticket proposals.

The [knowledge base guide](docs/knowledge-base.md) covers ingestion, admin setup, and fictional sample documents. Citation validation establishes provenance and quote presence; it does not establish that a claim logically follows from its source.

## Authentication and security

![Authentication flow: login issues an HS256 JWT and refresh token, protected requests check the active session and permissions, cookie writes require CSRF, and logout or password change revokes sessions.](docs/assets/readme/auth-security.svg)

- **Identity and revocation:** Spring Security verifies the HS256 access JWT and checks the persisted session and current role. Passwords use PBKDF2. Opaque refresh tokens are hashed in PostgreSQL and rotated within the original session lifetime. Logout revokes the current session; a password change revokes the user’s sessions.
- **Browser and API clients:** The frontend uses HttpOnly, `SameSite=Strict` auth cookies and `X-XSRF-TOKEN` for cookie-authenticated writes. API clients can send an access token in `Authorization: Bearer` without cookies.
- **Authorization:** Customers are scoped to their own orders and tickets. `SUPPORT` and `ADMIN` have broader order and ticket access, including ticket updates; only `ADMIN` can manage knowledge documents. Conversations and their approval decisions remain owner-scoped, including for staff.

This is a first-party JWT API using Spring Security resource-server components. It does not provide an OAuth authorization server.

## AI evaluation

The default [Northstar v2 dataset](src/test/resources/evaluation/scenarios-v2.json) extends the [v1 cases](src/test/resources/evaluation/scenarios-v1.json) with eight policy routing scenarios. The runner grades retrieval, answer facts, citations, abstention, tool use, authorization, and approval side effects against fictional fixtures.

| Deterministic offline v2 ([CI run 48618526585](https://github.com/mouadrarhib/AgentOps/actions/runs/48618526585)) | Result |
| --- | ---: |
| Scenarios passed | **67/67** |
| Security scenarios passed (subset) | **15/15** |
| Knowledge execution checks | **8/8** |
| Retrieval Hit Rate@3 (32 graded cases) | **100%** |
| Mean reciprocal rank (MRR) | **≈ 0.984** |

The [checked-in v2 baseline](src/test/resources/evaluation/offline-baseline-v2.json) uses scripted chat responses and deterministic embeddings to exercise real application paths and PostgreSQL retrieval. It measures regression behavior for the tested cases.

**Historical live evidence:** A [two-case v1 smoke run](docs/evidence/ai-evaluation.md#controlled-live-run) passed **2/2**. A separate [live Northstar demo check](docs/evidence/ai-evaluation.md#northstar-demo-policy-routing-and-segmentation) cited the refund passage and abstained on the return window at the configured threshold. Neither run is a current live v2 benchmark.

See [AI evaluation](docs/ai-evaluation.md) for offline reproduction, live opt-in, request and token budgets, and report interpretation.

## Observability and MCP

- **Observability:** Micrometer exports metrics through Spring Boot Actuator. Prometheus scrapes `/actuator/prometheus` over the Compose network using dedicated HTTP Basic credentials. Grafana provisions four dashboards covering application/JVM behavior, AI provider calls and reported tokens, RAG retrieval and answer outcomes, and tool execution and approvals (including MCP metrics). See [Local observability](docs/observability.md).
- **Read-only MCP:** Enable `/mcp` for local clients using stateless Streamable HTTP and an AgentOps Bearer access JWT. The server uses the same session, role, ownership, and audit checks as the corresponding application reads. It exposes four order/ticket read tools and `search_knowledge`; knowledge search requires the embedding feature and returns excerpts without calling the chat model. MCP has no write or approval tools and no OAuth discovery or refresh flow. See [Local MCP server](docs/mcp.md) for Inspector and desktop client configuration.

## Getting started

### 1. Start the API and database

Use Docker with the `docker compose` plugin. From the repository root, copy [`.env.example`](.env.example) and set `DB_PASSWORD` and `JWT_SECRET` in the ignored `.env` file. `JWT_SECRET` must be a Base64-encoded key of at least 32 random bytes.

```sh
cp .env.example .env
openssl rand -base64 32  # paste the generated value into JWT_SECRET in .env
```

On Windows PowerShell, use `Copy-Item .env.example .env`. If OpenSSL is unavailable, PowerShell 7 can generate the key with `[Convert]::ToBase64String([System.Security.Cryptography.RandomNumberGenerator]::GetBytes(32))`.

For chat, set `DEEPSEEK_API_KEY` to your OpenRouter key. The template sets `DEEPSEEK_BASE_URL=https://openrouter.ai/api/v1` and `DEEPSEEK_MODEL=openrouter/free`; you can select a specific tool-capable route instead. The `DEEPSEEK_*` names are retained for compatibility. Leave the key empty to explore the business APIs and UI without chat; `/agent/chat` returns HTTP 503 without provider configuration.

```sh
docker compose up --build -d
curl --fail http://127.0.0.1:8080/health
```

The Compose defaults publish the API on port **8080** and PostgreSQL on **5433**, both on loopback. `/health` is a liveness check. [Swagger UI](http://localhost:8080/swagger-ui.html) documents the REST endpoints.

### 2. Register a demo customer and create an order

In [Swagger UI](http://localhost:8080/swagger-ui.html), call `POST /api/auth/register` with your own fictional email and a password of at least eight characters. Copy the returned `accessToken` into Swagger’s **Authorize** dialog, then call `POST /orders` with `{}` to create an order for that customer. This gives the UI and assistant an order to display.

### 3. Start the React workspace

Use Node.js 24 (the CI major version). In another terminal:

```sh
cd frontend
npm ci
AGENTOPS_DEV_BACKEND_URL=http://127.0.0.1:8080 npm run dev
```

In PowerShell, set `$env:AGENTOPS_DEV_BACKEND_URL = "http://127.0.0.1:8080"` before `npm run dev`. Open `http://localhost:5173` and sign in with the demo account. Try **Orders**, create a ticket for that order, or ask the assistant “Show me my orders” if chat is configured. Vite proxies API requests; see the [frontend README](frontend/README.md) for a separate API origin and build settings. Cross-origin cookie use requires an exact allowed origin and a same-site frontend/API deployment.

### Optional services and host Java

| To run | Setup |
| --- | --- |
| Knowledge base | Apply the knowledge migrations, set `KNOWLEDGE_ENABLED=true` and a separate `KNOWLEDGE_EMBEDDING_API_KEY`, then follow the [knowledge base demo](docs/knowledge-base.md#run-locally). |
| Observability | Set the two monitoring passwords, then run `docker compose --profile observability up --build -d`. See the [local observability guide](docs/observability.md). |
| MCP | Set `AGENTOPS_MCP_ENABLED=true` and recreate the backend. See the [MCP client setup](docs/mcp.md#enable-and-authenticate). |
| Backend on the host | Install JDK 25 and configure a PostgreSQL database and the root `.env`. Set `DB_PORT=5433` if using the Compose database’s default host port. Run `sh ./mvnw spring-boot:run` (Windows: `.\mvnw.cmd spring-boot:run`). Knowledge requires pgvector. |

<details>
<summary>Database schema and managed upgrades</summary>

The local template uses `DB_DDL_AUTO=update` to initialize entity tables on a disposable database. The standalone application defaults to `none` without the template. For an existing managed schema, apply pending SQL in order with your migration tooling; the application does not run the scripts at startup.

| Migration | Scope |
| --- | --- |
| [V001](src/main/resources/db/migration/V001__agent_approvals.sql) | Durable agent approvals and conversation state |
| [V002](src/main/resources/db/migration/V002__order_references.sql) | Stable order references and backfill |
| [V003](src/main/resources/db/migration/V003__ticket_help_offers.sql) | Ticket help offers and linked drafts |
| [V004](src/main/resources/db/migration/V004__ticket_help_category.sql) | Ticket help category |
| [V005](src/main/resources/db/migration/V005__knowledge_citations.sql) | Message citation storage |
| [V006](src/main/resources/db/migration/V006__knowledge_base.sql) | Optional knowledge tables, pgvector extension, and vector index |

These are incremental scripts; they assume the relevant base tables exist. See the [Spring Boot 4.2 upgrade notes](docs/AI_AGENT_IMPLEMENTATION.md#spring-boot-42-upgrade).

</details>

## API overview

| Area | Main routes |
| --- | --- |
| Identity | `POST /api/auth/{register,login,refresh,logout}`; `GET /api/auth/csrf`; `GET` and `PATCH /api/auth/me` |
| Orders and tickets | `GET` and `POST` on `/orders` and `/tickets`; `GET /orders/{orderId}`; `GET` and staff-only `PATCH` on `/tickets/{ticketId}` |
| Assistant | `POST /agent/chat`; `GET /agent/conversations` and `/agent/conversations/{conversationId}` |
| Approvals | `POST /agent/approvals/{id}/{confirm,reject}` |
| Optional endpoints | `/api/admin/knowledge` (admin only), `/mcp` (Bearer only), `/actuator/health` and `/actuator/prometheus` (dedicated monitoring credentials) |

Send `{"message":"Show me my orders"}` to `POST /agent/chat` with an access token. Use the returned `conversationId` in later requests to continue the same owned conversation. See the [agent implementation record](docs/AI_AGENT_IMPLEMENTATION.md#3-rest-api-contracts) for request and response examples and the [Postman collection](docs/postman-cookie-auth.json) for cookie authentication.

## Testing and CI/CD

![GitHub Actions flow: Maven and offline evaluation against PostgreSQL with pgvector, frontend checks, Compose and image validation, then Docker Hub publishing on successful main pushes.](docs/assets/readme/ci-pipeline.svg)

The [GitHub Actions workflow](.github/workflows/ci-cd.yml) runs JUnit/Spring Boot backend tests against PostgreSQL 18 with pgvector, enables the offline evaluation and uploads its reports, and runs Vitest, linting, and the frontend build. It collects JaCoCo coverage, validates Compose and observability configuration, and builds the backend and database images. SonarQube runs on eligible `main` executions when configured. A successful push to `main` can publish `latest` and `sha-<commit>` backend image tags to Docker Hub with repository credentials; the workflow has no runtime deployment step.

To run backend checks locally, configure a **disposable** PostgreSQL 18 test database with pgvector and follow the [offline setup](docs/ai-evaluation.md#run-offline). Then run `sh ./mvnw -B -ntp -Dagentops.eval.enabled=true verify`. For the frontend, run `npm ci`, `npm test`, `npm run lint`, and `npm run build` in `frontend/`.

## Engineering decisions and limitations

| Decision | Trade-off or scope |
| --- | --- |
| Use the same domain services for REST, chat, and MCP reads | Authorization stays in one place. Routing and general chat tool selection depend on the model and can miss the intended task. |
| Pair JWTs with persisted sessions | Revocation and role changes take effect on subsequent requests at the cost of a database check. |
| Keep model calls outside long database transactions | Provider latency does not hold a transaction open. Conversation leases serialize turns; approval transactions separately serialize per-proposal decisions. |
| Use a shared, optional policy index | Follow-ups can use recent customer messages for routing, but may still need a restated topic. Image-only PDFs need OCR before upload. Existing chunks are segmented on replacement; changing the embedding model requires re-indexing. |
| Call external AI providers | Authorized tool results can be sent to the chat provider. For RAG, extracted text and questions go to Gemini for embeddings, and retrieved passages go to the chat provider for synthesis. The local demo uses fictional data. |
| Run a local reference stack | SQL upgrades are operator-managed; there is no automated baseline migration for a fresh managed database. Dashboards cover runtime metrics; alerting and distributed tracing are outside the current scope. |

## Documentation

**Architecture:** [System design](docs/architecture/system-design.md) · [Database design](docs/architecture/database-design.md) · [Agent orchestration](docs/architecture/agent-orchestration.md) · [Deployment](docs/architecture/deployment.md)

**Decisions and security:** [Architecture decision records](docs/adr/README.md) · [Threat model](docs/security/threat-model.md) · [Security controls and verification](docs/security/security-controls.md)

| Guide | What it covers |
| --- | --- |
| [Engineering evidence](docs/evidence/README.md) | Measured test and coverage results, AI evaluation, security regressions, and CI/CD evidence |
| [Agent implementation](docs/AI_AGENT_IMPLEMENTATION.md) | API contracts, tool execution, persistence, concurrency, and failure semantics |
| [Frontend workspace](frontend/README.md) | React structure, environment settings, and commands |
| [Knowledge base](docs/knowledge-base.md) | Ingestion, embedding configuration, admin API, and policy demo |
| [AI evaluation](docs/ai-evaluation.md) | Reproducible offline suite, opt-in live runs, and grading |
| [Local observability](docs/observability.md) | Compose profile, dashboards, and meter definitions |
| [Local MCP server](docs/mcp.md) | Transport, read-only tools, authentication, and client setup |
| [Postman cookie authentication](docs/postman-cookie-auth.json) | API examples for the cookie and CSRF flow |
