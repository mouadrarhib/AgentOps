<div align="center">

<img src="docs/assets/readme/hero.svg" alt="AgentOps: AI-assisted support, grounded in your backend" width="100%">

<h1>AgentOps</h1>

<p><strong>AI-powered support, from the conversation to the underlying order or ticket.</strong></p>

<p>A full-stack support workspace with a React frontend and a Spring Boot API. Authenticated AI tool calling, ownership-aware services, and auditable actions keep each answer grounded in your data.</p>

<p>
  <img src="https://img.shields.io/badge/Java-25-5274EF?style=flat-square" alt="Java 25">
  <img src="https://img.shields.io/badge/Spring%20Boot-4.2.0-5274EF?style=flat-square" alt="Spring Boot 4.2.0">
  <img src="https://img.shields.io/badge/PostgreSQL-18-5274EF?style=flat-square" alt="PostgreSQL 18">
  <img src="https://img.shields.io/badge/Auth-JWT-5274EF?style=flat-square" alt="JWT authentication">
  <img src="https://img.shields.io/badge/Container-Docker-5274EF?style=flat-square" alt="Docker">
  <img src="https://img.shields.io/badge/Frontend-React%20%2B%20TypeScript%20%2B%20Vite-5274EF?style=flat-square" alt="React, TypeScript, and Vite frontend">
</p>

<p><a href="#system-architecture">Architecture</a> · <a href="#how-the-agent-works">Agent workflow</a> · <a href="#getting-started">Run locally</a> · <a href="#api-overview">API</a></p>

</div>

## What is AgentOps?

AgentOps pairs a standalone React support workspace in [`frontend/`](frontend/) with REST APIs for users, orders, support tickets, and an AI assistant. Sign in to view account-scoped orders and tickets, create a ticket for an authorized order, or ask the assistant to look up records. The agent can request the `list_orders` tool; Java executes that request through the same order service used by the REST API, then returns the authorized result to the model for a readable reply.

The model selects a *proposed* tool call; it does not query PostgreSQL or change records itself. Spring Security, tool validation, and the domain services remain responsible for access and business rules.

### At a glance

| Capability | What the repository implements |
| --- | --- |
| AI support | Multi-round tool calling with six bounded order and ticket tools; provider timeout, output, and tool-call limits. |
| Frontend | Responsive React + TypeScript + Vite workspace with beUI controls, login, account-scoped orders and tickets, ticket creation, staff ticket updates, AI conversations, and cookie-based session handling. |
| Business API | Paginated order and ticket reads, ticket creation and staff updates, plus registration and profile endpoints. |
| Security | HS256 access JWTs tied to persisted sessions; rotating refresh tokens; customer ownership and staff role checks. |
| Traceability | Stored user/assistant conversation messages and persisted tool execution outcomes. |
| Delivery | PostgreSQL-backed integration tests, JaCoCo reports, optional SonarQube analysis, and validated Docker builds in GitHub Actions. |

## System architecture

![Architecture: client, Spring Security, Spring Boot APIs, agent orchestration, LLM, tool executor, domain services, and PostgreSQL](docs/assets/readme/architecture.svg)

The React client lives in `frontend/` and calls the existing REST endpoints. The backend remains at the repository root, with its own Maven build, Dockerfile, Compose setup, and CI workflow. Vite proxies API requests during local development; the frontend can be built and deployed independently.

The `/agent/chat` controller delegates to `AgentServiceImpl`. `AgentChatModelAdapter` uses Spring AI 2.1.0’s `ChatModel` to send conversation messages and function schemas to an OpenAI-compatible chat completions endpoint. `AgentToolExecutor` validates each requested call. It runs reads through `OrderService` and `TicketService`, and stages ticket write proposals. Confirmations continue to go through the existing approval service and `TicketService`.

For OpenRouter, use the values in `.env.example`: `DEEPSEEK_BASE_URL=https://openrouter.ai/api/v1`, `DEEPSEEK_MODEL=openrouter/free` (or a specific tool-capable OpenRouter model), and `DEEPSEEK_API_KEY` set to your OpenRouter key. These variable names and the DeepSeek defaults when no overrides are supplied are retained for existing installations. Existing OpenRouter setups can keep their current values.

## How the agent works

![Agent workflow: authenticated message, model tool request, Java validation and execution, result to model, final answer, persistence and audit](docs/assets/readme/agent-workflow.svg)

1. The client sends `{"message":"Show me my orders"}` to `POST /agent/chat` with a valid access token.
2. Spring Security validates the JWT and its persisted session. The conversation store records the user message and loads recent messages owned by that user.
3. The backend sends context and the tools allowed for that role to the model.
4. The model may request `list_orders`. This is a request for Java to act, not a database query by the model.
5. `AgentToolExecutor` validates the name and arguments; `OrderService` applies ownership rules and reads the database. The execution outcome is audited.
6. The structured tool result goes back to the model, which writes the final response. AgentOps stores the assistant message and returns it to the client.

The orchestration loop has configurable limits for tool rounds and total calls. Only user and assistant messages are stored as conversation history; tool protocol messages are used during the active turn.

## Agent tools and permissions

![Tool permissions: customer access is scoped to owned data; support and admin can also update tickets](docs/assets/readme/tools-permissions.svg)

| Tool | Purpose | CUSTOMER | SUPPORT / ADMIN |
| --- | --- | :---: | :---: |
| `get_order` | Read one visible order | Own | Available |
| `list_orders` | Page through visible orders | Own | Available |
| `get_ticket` | Read one visible ticket | Own | Available |
| `list_tickets` | Filter and page visible tickets | Own | Available |
| `create_ticket` | Propose opening a ticket for an authorized order | Own order | Available |
| `update_ticket` | Propose changing status, priority, or assignment | — | Available |
| `search_knowledge` | Cite published policies and FAQs when the [knowledge base](docs/knowledge-base.md) is enabled | Read | Read |

The customer tool list excludes `update_ticket`; the service layer also checks authorization if a call is attempted. The executor validates arguments and audits the tool outcome. For write tools, a successful tool outcome means the proposal passed validation.

### Approving ticket changes

Review the exact target and changes on the assistant's confirmation card, then select **Confirm** or **Reject**. Cards come from server-owned approval records and are available when reopening the conversation. They expire 15 minutes after publication. The model cannot confirm, reject, or change a saved proposal.

Confirmation rechecks the caller's role and target access. Concurrent or repeated decisions for the same approval ID return the stored outcome; an approved ticket mutation and its receipt commit in one PostgreSQL transaction. A failed provider reply publishes no proposals. Identical proposals in one completed reply share a card; proposals from later turns require separate confirmation. Direct ticket REST requests keep their existing behavior.

## Authentication and security

![Authentication: login creates a stored session and tokens; protected requests check session and permissions; refresh rotates and logout revokes](docs/assets/readme/auth-security.svg)

- The backend registration endpoint creates a `CUSTOMER`; the frontend provides login for existing accounts. Login creates a database-backed session. Passwords are encoded with PBKDF2.
- The API returns a signed HS256 access JWT and an opaque refresh token, and writes both as HttpOnly, SameSite Strict cookies. Clients can instead use the access token in an `Authorization: Bearer` header.
- Each authenticated request validates JWT issuer, expiry, claims, and its live session/role in PostgreSQL. Logout revokes the current session; a password change revokes the user's sessions.
- Refresh tokens are stored as hashes, rotated on refresh, and bounded by the original session expiry. Cookie-authenticated state-changing requests require a CSRF token; Bearer-only requests can use the API without cookies.
- Customer reads are scoped to their own orders, tickets, and conversations. Staff roles can access broader order/ticket operations. Validation errors and API failures use structured Problem Details responses.

This is a first-party JWT API using Spring Security's resource-server components; it does not run an OAuth authorization server.

## Tech stack

| Layer | Technologies |
| --- | --- |
| Backend | Java 25, Spring Boot 4.2.0, Spring Web MVC, Spring Data JPA, Bean Validation, Maven Wrapper |
| Frontend | React 19, TypeScript, Vite, Tailwind CSS 4, beUI motion button |
| AI | Spring AI 2.1.0 `ChatModel`, OpenRouter-compatible chat completions, application-controlled tool calling |
| Identity | Spring Security, HS256 JWT, PBKDF2, persisted refresh sessions, CSRF protection for cookie requests |
| Data | PostgreSQL 18, JPA entities and repositories |
| Quality | JUnit/Spring Boot tests, JaCoCo, optional SonarQube, springdoc OpenAPI |
| Delivery | Docker multi-stage build, Docker Compose, GitHub Actions, Docker Hub publishing when configured |

## Frontend workspace

The React app opens on the **AI assistant**, with a prominent assistant entry in the navigation. An overview shows counts and recent records from live API responses. Customers can read their own orders and tickets and create a ticket for an authorized order. SUPPORT and ADMIN can also update ticket status, priority, and assignment. Record lists, details, forms, and chat share loading, empty, error, and confirmation patterns across desktop and mobile layouts.

The browser uses HttpOnly cookies, a CSRF token for writes, and session refresh through the shared API client. The backend remains the authority for ownership and role permissions. The frontend is an independent Vite app; Docker Compose in this repository runs PostgreSQL and Spring Boot, so start Vite separately for the full local experience. See the [frontend README](frontend/README.md) for its structure and environment settings.

## Getting started

### Frontend · local development

Start the backend using either option below, then in another terminal:

```powershell
cd frontend
npm install
npm run dev
```

Open the URL printed by Vite (`http://localhost:5173`). The Vite dev server proxies the API, agent, order, and ticket routes to `http://localhost:8080`. Sign in with an existing account; the frontend has no registration page. The backend still exposes `POST /api/auth/register` for creating a customer account through the API. The browser uses HttpOnly auth cookies, requests a CSRF token before writes, and uses the rotating refresh cookie to restore an expired session after reload. It does not keep token values in JavaScript storage. For a separate production origin, set `VITE_API_BASE_URL` and include that exact origin in `CORS_ALLOWED_ORIGINS`. Build the frontend independently with `npm run build`.

### Option A · Docker Compose

Install Docker Desktop, copy the environment template, and replace the placeholder database password and JWT secret. A Java installation is not needed on the host for this path.

```powershell
Copy-Item .env.example .env
# Edit .env: set DB_PASSWORD and JWT_SECRET; add DEEPSEEK_API_KEY for chat.
docker compose up --build -d
curl.exe http://localhost:8080/health
```

Generate a Base64 secret from at least 32 random bytes, for example in PowerShell:

```powershell
$bytes = New-Object byte[] 32
[System.Security.Cryptography.RandomNumberGenerator]::Fill($bytes)
[Convert]::ToBase64String($bytes)
```

Place the printed value in `JWT_SECRET` in `.env`. Compose starts PostgreSQL and the backend, publishes the API on `localhost:8080` and PostgreSQL on `localhost:5433` by default, and waits for the database health check. `GET /health` returns `{"status":"UP"}` as a liveness response; it does not test the database or AI provider.

For local metrics and four provisioned Grafana dashboards, see [Local observability](docs/observability.md).
To connect a local MCP client to read-only AgentOps tools, see [Local MCP server](docs/mcp.md).

### Option B · local Java and PostgreSQL

Install **JDK 25** and PostgreSQL. Create a database named `agentops`, then copy `.env.example` to `.env` and set `DB_PASSWORD` and `JWT_SECRET`. The template sets `DB_DDL_AUTO=update` for local development; the application default is `none` if unset. Run from the repository root:

```powershell
.\mvnw.cmd spring-boot:run
```

On macOS/Linux, use `cp .env.example .env` and `./mvnw spring-boot:run`. The default local connection is `localhost:5432/agentops` with user `postgres`. Environment variables can override values in the root `.env` file. Leave `DEEPSEEK_API_KEY` empty to explore non-AI endpoints; chat returns HTTP 503 until a provider key is configured. API docs are at [`/swagger-ui.html`](http://localhost:8080/swagger-ui.html) while the server is running.

> **Database setup:** `update` can create the schema for disposable local development. For an existing managed AgentOps schema, apply [V001__agent_approvals.sql](src/main/resources/db/migration/V001__agent_approvals.sql) once before deploying the new backend with `DB_DDL_AUTO=validate` (or `none`). Use your deployment migration tooling or `psql -v ON_ERROR_STOP=1 -f src/main/resources/db/migration/V001__agent_approvals.sql` against the target database. The application does not run this script at startup, and the script assumes the existing `users`, `conversations`, and `messages` tables.

Apply [V002__order_references.sql](src/main/resources/db/migration/V002__order_references.sql) to backfill stable order references and generate them for future orders. Customers pick an order by reference when creating a ticket; the ticket API still accepts `orderId`.

Apply [V003__ticket_help_offers.sql](src/main/resources/db/migration/V003__ticket_help_offers.sql) to store follow-up choices when the assistant offers ticket help for a verified order.
Apply [V004__ticket_help_category.sql](src/main/resources/db/migration/V004__ticket_help_category.sql) to store the assistant’s chosen category with the offer. Offers created before this migration fall back to `OTHER`.

Apply [V005__knowledge_citations.sql](src/main/resources/db/migration/V005__knowledge_citations.sql) to add citation storage. If you enable the optional RAG knowledge base, also apply [V006__knowledge_base.sql](src/main/resources/db/migration/V006__knowledge_base.sql). See the [knowledge base guide](docs/knowledge-base.md) for ingestion, configuration, administrator access, and fictional demo documents.

The Spring Boot 4.2 upgrade adds no schema migration. Apply only pending AgentOps migrations as needed; see the [upgrade notes](docs/AI_AGENT_IMPLEMENTATION.md#spring-boot-42-upgrade).

### Frontend access (CORS)

Local Docker Compose and `.env.example` allow `http://localhost:5173` and the assistant preview at `http://localhost:5174`. For an existing `.env`, add the preview origin to `CORS_ALLOWED_ORIGINS` and recreate the backend container if requests from the preview return 403. For other frontends, set a comma-separated list of exact origins (scheme, host, and port), such as `https://app.example.com`.

Allowed preflights cover `GET`, `POST`, and `PATCH`, plus `PUT` and `DELETE` on the administrator knowledge routes. Request headers include `Authorization`, `Content-Type`, and `X-XSRF-TOKEN`. The API permits credentials for listed origins and exposes the `Location` response header. CORS does not replace authentication: send a Bearer token, or use `credentials: "include"` for the cookie flow. Cookie-based writes still require a CSRF token. Cookies use `SameSite=Strict`, so a frontend hosted on a different *site* must use Bearer tokens or a same-site deployment.

## API overview

| Area | Endpoints | Access |
| --- | --- | --- |
| Health | `GET /health` | Public liveness |
| Auth | `GET /api/auth/csrf`, `POST /api/auth/register`, `POST /api/auth/login`, `POST /api/auth/refresh` | Public |
| Account | `GET /api/auth/me`, `PATCH /api/auth/me`, `POST /api/auth/logout` | Authenticated |
| Orders | `POST /orders`, `GET /orders`, `GET /orders/{orderId}` | Authenticated; scoped by role/owner |
| Tickets | `POST /tickets`, `GET /tickets`, `GET /tickets/{ticketId}`, `PATCH /tickets/{ticketId}` | Authenticated; staff only for update |
| Agent | `POST /agent/chat`, `GET /agent/conversations`, `GET /agent/conversations/{conversationId}` | Authenticated; own conversations |
| Agent approvals | `POST /agent/approvals/{id}/confirm`, `POST /agent/approvals/{id}/reject` | Authenticated; proposal and conversation owner only |

Example with a Bearer token from the register or login response:

```http
POST /agent/chat HTTP/1.1
Authorization: Bearer <access-token>
Content-Type: application/json

{"message":"Show me my orders"}
```

```json
{
  "conversationId": 12,
  "reply": {
    "id": 34,
    "conversationId": 12,
    "role": "ASSISTANT",
    "content": "You have one visible order: #7.",
    "createdAt": "2026-10-15T12:00:00Z"
  },
  "toolCalls": 1,
  "approvals": []
}
```

The response above is **illustrative**; IDs, wording, and tool count depend on stored data and the model response. Pass `conversationId` in a later chat request to continue an owned conversation. For cookie-based clients, obtain a CSRF token with `GET /api/auth/csrf` and send it on state-changing requests.

## Testing and CI/CD

See [AI evaluation](docs/ai-evaluation.md) for the versioned RAG and agent
scenario suite, deterministic CI reports, and an opt-in live provider run.

![CI pipeline: PostgreSQL-backed Maven verify and JaCoCo, optional SonarQube, Docker build validation, conditional Docker Hub publishing](docs/assets/readme/ci-pipeline.svg)

Integration tests need a disposable PostgreSQL 18 database with pgvector available. With that test database configured, run:

```powershell
.\mvnw.cmd clean verify
```

`verify` runs tests, packages the application, and writes JaCoCo reports to `target/site/jacoco/`. Agent tests use a local HTTP chat stub and deterministic embeddings. GitHub Actions runs against PostgreSQL 18 with pgvector, tests and builds the frontend, uploads test and coverage artifacts, and validates the backend and Compose database builds. SonarQube analysis runs on non-PR `main` executions when `SONAR_HOST_URL` is configured, and waits for its quality gate. A successful push to `main` publishes `latest` and commit SHA tags to Docker Hub when the required Docker Hub credentials are configured. The workflow does not deploy the image to a running environment.

## Project layout

```text
src/main/java/com/AgentOps/
├── agent/          # Provider client, tool executor, conversations, audit
├── controllers/    # Auth, order, ticket, agent, and health endpoints
├── services/       # Business interfaces and implementations
├── security/       # JWT, cookies, session validation, request security
├── entities/       # Persisted domain and session models
├── repositories/   # Spring Data access
├── dto/            # Request and response contracts
└── exceptions/     # API errors and validation responses
src/test/java/com/AgentOps/  # Unit and integration tests
frontend/                    # Independent React + TypeScript + Vite app
docs/assets/readme/          # Original README diagrams
Dockerfile · compose.yaml · .github/workflows/ci-cd.yml
```

## Engineering decisions

- **Tools reuse business services.** Agent requests pass through the same authorization and validation rules as REST requests.
- **Sessions make access-token revocation meaningful.** JWT signature validation is paired with a database session check; refresh secrets are hashed and rotated.
- **Provider calls stay outside a long database transaction.** Conversation work and tool operations use their own persistence boundaries while the network request runs.
- **Agent scope is bounded.** The model receives role-specific tool definitions, and the server enforces schema, call count, result size, and service permissions.
- **Approvals are durable and single-use.** A row lock serializes decisions across requests and backend instances. The approval row stores the decision and the ID of the affected ticket.
- **History and audits serve different purposes.** Conversation history stores user/assistant messages; tool audits record reads and proposal attempts.

## Roadmap

Potential next steps: an automated baseline migration for fresh managed databases, deployment and operational monitoring, and provider compatibility tests for selected OpenRouter models.

---

Built to demonstrate how a Java backend can give an AI assistant useful tools while keeping business decisions in tested services.
