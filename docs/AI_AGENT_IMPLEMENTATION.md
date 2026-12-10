# AI Agent and Conversations — Implementation Record

This document describes the AI agent feature implemented in AgentOps. It covers
the actual code, API contracts, database changes, configuration, authorization,
tool execution, and verification. It does not describe planned features as completed.

## 1. Delivered functionality

The application now supports:

- Sending a message through an OpenAI-compatible chat provider such as OpenRouter and returning a synchronous AI response.
- Starting a conversation or continuing an existing conversation.
- Persisting user messages and completed assistant replies in PostgreSQL.
- Listing the authenticated user's conversations.
- Reading an owned conversation with paginated messages.
- Executing allowlisted reads and preparing validated ticket write proposals through existing business services.
- Persisting ticket approvals and accepting explicit confirmation or rejection from the conversation owner.
- Recording successful, failed, and denied tool calls in `tool_audit`.

The provider adapter uses Spring AI's `ChatModel`. AgentOps still owns tool
execution, approvals, and PostgreSQL conversation persistence.

### Spring Boot 4.2 upgrade

AgentOps uses Java 25, Spring Boot 4.2.0, and Springdoc OpenAPI 3.2.1.
[Spring Boot’s system requirements](https://docs.spring.io/spring-boot/4.2/system-requirements.html)
include Java 25. [Spring AI 2.1.0’s release POM](https://github.com/spring-projects/spring-ai/blob/v2.1.0/pom.xml)
uses Boot 4.2.0, which [Spring Initializr](https://start.spring.io/) also pairs
with Spring AI 2.1.0. The Maven BOM pins Spring AI to 2.1.0. AgentOps uses
`spring-ai-openai` and the matching OpenAI SDK OkHttp transport so the adapter
can control request deadlines, redirects, retries, and response size.

The Boot parent manages Spring Framework 7.1.0, Spring Security 7.2.0,
Spring Data 2026.1.0, Hibernate ORM 7.4.15.Final, Jackson 3.1.8 and PostgreSQL
JDBC 42.7.14. Springdoc is pinned independently to its Boot 4.2-compatible
release.

Spring Security 7.2 configures the existing bearer/cookie token resolver through
`BearerTokenAuthenticationConverter`. The JWT validation, role mapping, filter
placement, and cookie CSRF rules are unchanged. Production Jackson 3 tree
readers use `asString()` in place of the deprecated `asText()` alias, preserving
existing coercion and tool validation behavior.

Spring MVC 7.1 no longer populates `ProblemDetail.instance` automatically.
`GlobalExceptionHandler` now adds the request path when `instance` is absent
so existing error responses keep the same shape.

No database changes are required by Boot 4.2. Existing PostgreSQL installations
must already have the AgentOps schema and migrations they use. Validate the
upgrade against a copy with `DB_DDL_AUTO=validate` before replacing a deployed
instance. The Java 25 Dockerfile and GitHub Actions Java/PostgreSQL versions
already meet the requirements. If an external deployment configures forwarded
headers, review the new property names and behavior in the
[Spring Boot 4.2 release notes](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-4.2-Release-Notes#forwarded-headers).

## 2. Architecture and responsibilities

```mermaid
flowchart TD
    Client[Authenticated API client] --> Controller[AgentController]
    Controller --> Service[AgentService / AgentServiceImpl]
    Service --> Security[SecurityHelper]
    Service --> Store[ConversationStore]
    Store --> HistoryDB[(Conversations and messages)]
    Service --> Router[PolicyRouter]
    Router --> Provider
    Service --> Provider[AgentChatModelAdapter]
    Provider --> Model[Spring AI OpenAiChatModel]
    Model --> Gateway[OpenRouter Chat Completions API]
    Service --> Executor[AgentToolExecutor]
    Executor --> Business[Existing OrderService and TicketService]
    Executor --> Knowledge[KnowledgeService and pgvector]
    Service --> Answer[KnowledgeAnswerGenerator]
    Answer --> Provider
    Business --> BusinessDB[(Orders and tickets)]
    Executor --> Audit[ToolAuditService]
    Audit --> AuditDB[(Tool audit)]
    Store --> Approvals[AgentApprovalService]
    Controller -->|Confirm or reject| Approvals
    Approvals --> ApprovalDB[(Agent approvals)]
    Approvals -->|Confirm only| Business
```

| Component | Responsibility |
| --- | --- |
| `AgentController` | Expose chat, conversation history, and approval decisions. |
| `AgentService` | Define chat, conversation listing, and conversation detail operations. |
| `AgentServiceImpl` | Coordinate authentication, history, provider requests, tool execution, budgets, and final reply persistence. |
| `PolicyRouter` | Classify each turn without tools and validate standalone policy topics before dispatch. |
| `KnowledgeAnswerGenerator` | Synthesize from retrieved passages in isolation, validate citations, or abstain or fall back to excerpts. |
| `DeepSeekProperties` | Bind and validate environment-backed provider settings and execution limits. |
| `AgentChatModelAdapter` | Configure the Spring AI model, send schema-only prompts, validate responses, strip provider metadata, and translate failures into safe API exceptions. |
| `ConversationStore` | Own short database transactions for conversation claims, history, completed replies, and proposal publication. |
| `AgentToolExecutor` | Define the tool catalog, validate arguments, execute reads, and stage ticket proposals. |
| `AgentApprovalService` | Publish and retrieve structured proposals, serialize decisions by approval ID, and execute confirmed changes through `TicketService`. |
| `ToolAuditService` | Persist tool call actors, names, argument summaries, and statuses. |
| `AiProviderException` | Represent client-safe provider failures using the existing `ApiException` and `ProblemDetail` handling. |

Repository methods use Spring Data derived queries and `@Query`. No JPA
Specification classes or custom repository implementation classes were introduced.

## 3. REST API contracts

Every endpoint requires authentication. Use `Authorization: Bearer <accessToken>`
or the existing access cookie. Cookie-authenticated POST requests require the CSRF header.

### POST `/agent/chat`

Start a conversation:

```json
{
  "message": "Where is my order 123?"
}
```

Continue an existing conversation:

```json
{
  "conversationId": 42,
  "message": "Create a delivery support ticket for that order."
}
```

Validation:

- `message` is required, nonblank, and limited to 4000 characters.
- `conversationId` is optional; if supplied, it must be positive and owned by the caller.
- The server determines the user ID and message role. Clients cannot set the
  system prompt, provider configuration, or conversation owner.

Success returns HTTP 200 with an `AgentChatResponse`. Example values below are illustrative:

```json
{
  "conversationId": 42,
  "reply": {
    "id": 88,
    "conversationId": 42,
    "role": "ASSISTANT",
    "content": "Your order is currently pending.",
    "createdAt": "2026-10-13T12:00:00Z"
  },
  "toolCalls": 1,
  "approvals": []
}
```

`toolCalls` counts model-requested calls processed during the turn. Identical
validated proposals in the same reply produce a single approval in `approvals`.

### GET `/agent/conversations`

Optional query parameters:

| Parameter | Default | Validation |
| --- | --- | --- |
| `page` | `0` | Non-negative integer. |
| `size` | `20` | Between 1 and 100. |

Returns `ConversationPageResponse` with `content`, `page`, `size`, `totalElements`,
and `totalPages`. Each conversation contains `id`, `userId`, and `createdAt`.
Results are ordered by conversation ID descending.

### GET `/agent/conversations/{conversationId}`

The ID must be positive. Pagination uses `page=0` and `size=50` by default,
with the same page/size validation as above.

Returns `ConversationDetailResponse` containing:

- `conversation`: conversation metadata.
- `messages`: persisted `MessageResponse` objects, ordered by message ID ascending.
- `approvals`: structured approvals associated with assistant messages on the returned page.
- `page`, `size`, `totalElements`, `totalPages`: message pagination metadata.

Each message contains `id`, `conversationId`, `role`, `content`, and `createdAt`.
Requests for missing or inaccessible conversations return the same 404 response.
ADMIN and SUPPORT accounts do not gain access to another user's conversations.

### POST `/agent/approvals/{id}/confirm` and `/agent/approvals/{id}/reject`

Each request identifies the proposal by UUID and takes no action arguments. Only
the user who owns both the proposal and the conversation can decide. A missing or
inaccessible UUID returns 404. The response has the same shape as an entry in
`approvals`:

```json
{
  "id": "c84f6544-0435-4b7c-a196-ca073c9136d2",
  "messageId": 88,
  "actionType": "CREATE_TICKET",
  "arguments": {"orderId": "123", "category": "DELIVERY"},
  "status": "APPROVED",
  "expiresAt": "2026-10-13T12:15:00Z",
  "resultTicketId": "701"
}
```

IDs inside `arguments` and `resultTicketId` are decimal strings to preserve
64-bit precision in JavaScript. The decision endpoints return HTTP 200 with
`APPROVED` (executed), `REJECTED`, or `EXPIRED`, including if a prior decision
already won. `resultTicketId` is null until execution succeeds. If current
permissions or business rules prevent execution, the request returns the
corresponding API error without recording an approval. The React controls use
these structured fields; assistant text cannot create or trigger a decision control.

## 4. Chat execution flow

1. Resolve the authenticated user ID through `SecurityHelper`.
2. Check that a provider API key is configured. If not, return 503 before creating
   a conversation or saving a new message.
3. Create an owned conversation or lock and claim an existing owned conversation.
4. Save the new user message with role `USER`.
5. Load recent user/assistant history and prepend the server-owned system instructions.
6. Send a non-streaming `ChatModel` request to the configured gateway.
7. Validate requested tools, execute reads or stage ticket proposals, audit the
   result, and append it to the in-memory transcript. The provider receives
   `AWAITING_USER_CONFIRMATION` for a staged proposal.
8. When the provider returns a final answer, save it with role `ASSISTANT` and publish
   its staged proposals in the same transaction.
9. Release the conversation's processing claim in `finally`, including on failures.

The server instructions tell the model to use tools for factual backend data,
avoid inventing IDs or successful changes, request missing details, and only
propose ticket changes when explicitly requested. User text, tool output, and
model instructions cannot authorize a write; the confirmation endpoint is the
authorization boundary for agent proposals.

Intermediate assistant/tool protocol messages are not persisted as conversation
messages. Their execution outcomes are persisted in the audit table. Provider
reasoning content is not stored or exposed; requests disable thinking mode.

## 5. Available backend tools

| Tool | Required arguments | Optional arguments | Existing service operation |
| --- | --- | --- | --- |
| `get_order` | `orderId` | None. | `OrderService.getOrder` |
| `list_orders` | None. | `page`, `size` | `OrderService.listOrders` |
| `get_ticket` | `ticketId` | None. | `TicketService.getTicket` |
| `list_tickets` | None. | `status`, `priority`, `category`, `orderId`, `customerId`, `assignedToId`, `unassigned`, `page`, `size` | `TicketService.listTickets` |
| `create_ticket` | `orderId`, `category` | None. | `TicketService.checkCreateTicket`; `createTicket` only on confirmation |
| `update_ticket` | `ticketId` | `status`, `priority`, `assignedToId`, `unassign` | `TicketService.checkUpdateTicket`; `updateTicket` only on confirmation |

For `update_ticket`, the existing request validators require at least one update
and reject simultaneous assignment and `unassign=true`.

### Authorization

- Customers can query their own orders and tickets and create tickets for their
  own orders.
- SUPPORT and ADMIN can query customer records and create tickets on behalf of
  customers according to the existing services' rules.
- Only SUPPORT and ADMIN can update tickets. The update tool is also excluded
  from the tool definitions supplied for a customer.
- If the model nevertheless requests a forbidden operation, the underlying
  service still rejects it. Hiding a tool is not the authorization boundary.
- The model cannot supply an alternate authenticated user or role.

### Argument validation

Before dispatch, the executor checks:

- Tool name against a fixed allowlist.
- Arguments are a single JSON object with no duplicate keys.
- Required properties are present.
- No unknown properties are supplied.
- IDs are integral JSON numbers in the positive Java `long` range. String IDs,
  fractions, null values, and overflowing numbers are rejected.
- Enum values match the backend enums exactly.
- Boolean properties contain JSON booleans.
- Tool page numbers are 0–10000 and page sizes are 1–20.
- Existing Jakarta DTO validators pass, including cross-field assignment checks.

The agent has no tool for SQL, arbitrary network requests, code execution, order
changes, user management, payments, or approvals.

### Tool results and auditing

Successful results are returned to DeepSeek as JSON with a `data` property.
Failures use an `error` object with a safe status and message. API exceptions
with status 401, 403, or 404 are classified as `DENIED`; other API failures are
classified as `FAILURE`. Unexpected runtime failures produce a generic tool error.

Each processed tool call records:

| Audit field | Source |
| --- | --- |
| `user` | Authenticated caller. |
| `toolName` | Requested tool name. |
| `argumentsSummary` | Validated arguments, or a generic rejection summary. |
| `resultStatus` | `SUCCESS`, `FAILURE`, or `DENIED`. |
| `createdAt` | Existing entity-generated timestamp. |

Rejected raw arguments are not copied into audit summaries. `SUCCESS` for a write
tool records successful proposal validation, even if the provider fails before
publication. The approval row records the decision and mutation receipt.

## 6. Spring AI integration and configuration

The migration replaces the transport and per-request message mapping first:
`AgentServiceImpl` assembles Spring AI system, user, assistant, and tool-response
messages in memory. `AgentChatModelAdapter` submits them to `OpenAiChatModel` at
`<DEEPSEEK_BASE_URL>/chat/completions`. Configuration keys, database schema,
REST contracts, and the orchestration loop carry over. No conversation or
approval data conversion is required.

The adapter sends the existing JSON function schemas without registering any
Spring AI tool callbacks. `AgentServiceImpl` decides which requested calls to
forward to `AgentToolExecutor`; any write proposal still requires an
authenticated approval decision. No Spring AI advisors, chat-memory
repositories, or tool-execution loops are configured.

The initial routing request, isolated knowledge synthesis, and final budget-limited
general-chat request omit tool definitions and set `tool_choice=none`. A malformed
routing decision fails before dispatch. The client uses non-streaming completions and the configured
output limit. HTTP redirects and SDK retries are disabled. On OpenRouter the
adapter requests `reasoning.enabled=false`; on direct DeepSeek it sends
`thinking.type=disabled`. Regardless of the gateway, only assistant text and
validated function-call data are allowed into the next turn. Provider reasoning
fields are neither replayed nor persisted.

| Environment variable | Default | Bounds / purpose |
| --- | --- | --- |
| `DEEPSEEK_API_KEY` | Empty. | Required for live chat; other endpoints can run without it. |
| `DEEPSEEK_BASE_URL` | `https://api.deepseek.com` | HTTP(S) URL with a host and no credentials, query, or fragment. |
| `DEEPSEEK_MODEL` | `deepseek-flash` | Nonblank, configurable model identifier. |
| `DEEPSEEK_TIMEOUT_SECONDS` | `30` | 5–120 per provider request. |
| `DEEPSEEK_MAX_OUTPUT_TOKENS` | `2048` | 256–8192. |
| `AGENT_MAX_TOOL_ROUNDS` | `4` | 1–8 tool rounds. |
| `AGENT_MAX_TOOL_CALLS` | `8` | 1–16 total model-requested calls per turn. |
| `AGENT_CONTEXT_MESSAGES` | `40` | 2–100 recent messages. |

The HTTP client uses a 10-second connection timeout and a configured
per-request deadline, including the response body. Conversation context
is capped at 64000 characters, tool results at 20000 characters, and final
assistant content at 20000 characters. Recognizable planning text in the provider’s public reply is withheld.
The server retries once without adding the rejected draft to the transcript, then uses safe fallback copy if needed.
Oversized or malformed provider replies,
duplicate tool-call identifiers, and truncated final responses are rejected.

For OpenRouter, set these values in your ignored `.env` file:

```dotenv
DEEPSEEK_BASE_URL=https://openrouter.ai/api/v1
DEEPSEEK_MODEL=openrouter/free
DEEPSEEK_API_KEY=replace-with-your-openrouter-key
```

`.env.example` documents the settings; `application.yml` binds them under
`agent.deepseek`; `compose.yaml` passes them to the backend container.
Conversation text and authorized tool results are sent to the provider.

Protocol references and model selection:

- [Spring AI OpenAI Chat](https://docs.spring.io/spring-ai/reference/api/chat/openai-chat.html)
- [OpenRouter tool calling](https://openrouter.ai/docs/guides/features/tool-calling)
- [OpenRouter free router](https://openrouter.ai/openrouter/free): available models and provider routes can change. Check tool use and assistant follow-up with the exact model you deploy.

## 7. Persistence, concurrency, and failure semantics

### Database changes

| Entity/table | Change |
| --- | --- |
| `Conversation` / `conversations` | Add nullable `processing_token` (length 36) and `processing_started_at` fields. Add an index on `user_id`. |
| `Message` / `messages` | Add an index on `conversation_id`. Reuse existing role, content, and timestamp fields. |
| `ToolAudit` / `tool_audit` | Reuse the existing entity and table through a new repository/service. No new columns. |
| `AgentApproval` / `agent_approvals` | Dedicated action UUID, requester, conversation, assistant reply, immutable action type and validated arguments, status, expiry, decision time, and result ticket ID. |

The dormant `Approval` model and `approvals` table retain their existing
semantics. Apply [V001__agent_approvals.sql](../src/main/resources/db/migration/V001__agent_approvals.sql)
to an existing managed schema before deploying with `DB_DDL_AUTO=none` or
`validate`. This additive PostgreSQL migration is run by the operator, not on
startup. Local development can still use `DB_DDL_AUTO=update`.

### Conversation claims

An existing conversation is selected with `PESSIMISTIC_WRITE`, scoped to its
owner. A UUID processing token and start time identify the active turn. Another
chat turn for that conversation receives 409 while the claim is active.

The stale-claim interval is:

```text
timeoutSeconds × (maxToolRounds + 2) + 60 seconds
```

With default settings, the interval is 240 seconds. An expired claim can be
replaced when a new turn starts. Processing and final reply persistence check
the token so a superseded turn cannot complete the newer turn. Cleanup only
clears a claim when its token still matches.

### Transaction boundaries

`AgentServiceImpl.chat` is intentionally not transactional. Provider requests
do not hold a database transaction open. The conversation store verifies the
active turn and commits the final reply, its approvals, and the claim release
together.

A user message is saved before the first provider request. If the provider fails,
that message and any tool audits may remain, but the failed turn publishes no
approvals and changes no tickets.

Proposal identity is unique per assistant reply, action type, and canonical
arguments. The server-generated UUID is the durable idempotency key for decisions.
Confirmation and rejection load the owner-scoped row with a pessimistic write
lock. The first decision checks expiry under the lock (15 minutes after
publication). Confirmation checks the caller's current role and uses the same
ticket service checks as direct REST requests, including target ownership and
assignee permissions. The mutation and approval decision commit in the same
transaction. A rollback leaves the proposal pending and the ticket unchanged;
a retry after a committed decision returns the same receipt without execution.
Expired rows are displayed as expired on read and persisted as expired when
first acted on. There is no background expiry worker.

## 8. Error handling

Existing `GlobalExceptionHandler` returns `ProblemDetail` with
`application/problem+json`; this feature does not introduce `ResponseEntity` wrappers.

| Status | Situation |
| --- | --- |
| 400 | Invalid message, conversation ID, or pagination. |
| 401 | Missing, invalid, expired, or revoked bearer authentication. |
| 403 | Cookie request missing valid CSRF protection, or caller no longer has permission for the proposed action. |
| 404 | Missing or inaccessible conversation, approval, or action target. |
| 409 | An active turn is already generating a reply, or the turn was superseded. |
| 502 | Provider failure, invalid/truncated response or routing decision, repeated tool-call ID, or exhausted general tool-loop budget. |
| 503 | Missing provider key, upstream rate limit, or interrupted provider request. |
| 504 | Provider request timeout. |

Tool-level errors are ordinarily sent back to the provider inside the tool transcript
so it can explain the limitation. They do not automatically become the HTTP status
of a completed chat response. Provider error bodies and API credentials are not
returned to clients.

## 9. Files added and modified

Paths below are relative to the repository root.

### Added for the AI feature

```text
src/main/java/com/AgentOps/
  agent/
    AgentChatModelAdapter.java
    AgentToolExecutor.java
    ConversationStore.java
    DeepSeekProperties.java
    TicketAction.java
    ToolAuditService.java
  controllers/AgentController.java
  dto/request/AgentChatRequest.java
  dto/response/
    AgentApprovalResponse.java
    AgentChatResponse.java
    ConversationDetailResponse.java
    ConversationPageResponse.java
  exceptions/AiProviderException.java
  entities/AgentApproval.java
  repositories/
    AgentApprovalRepository.java
    ConversationRepository.java
    MessageRepository.java
    ToolAuditRepository.java
  services/AgentService.java
  services/AgentApprovalService.java
  services/servicesImp/AgentServiceImpl.java
src/test/java/com/AgentOps/
  agent/AgentChatModelAdapterTests.java
  AgentIntegrationTests.java
  AgentToolExecutorTests.java
src/main/resources/db/migration/V001__agent_approvals.sql
frontend/src/features/agent/ApprovalCard.tsx
```

### Modified for the AI feature

| File | Change |
| --- | --- |
| `src/main/java/com/AgentOps/entities/Conversation.java` | Processing claim fields and owner lookup index. |
| `src/main/java/com/AgentOps/entities/Message.java` | Conversation lookup index. |
| `src/main/resources/application.yml` | Environment-backed DeepSeek and execution settings. |
| `.env.example` | Example provider/execution variables. |
| `compose.yaml` | Forward those variables to the backend container. |
| `README.md` | Configuration, endpoint, tool, persistence, and testing documentation. |

`docs/AI_AGENT_IMPLEMENTATION.md` is the standalone implementation record added
after the feature was completed.

## 10. Verification performed

### Unit tests: `AgentToolExecutorTests`

- Unknown tools are denied without calling business services.
- Malformed JSON, unknown fields, wrong types, invalid IDs, and overflow are rejected.
- DTO cross-field validation rejects conflicting assignment requests.
- Ownership failures are returned as denied tool outcomes and audited.
- Successful tools invoke existing services and create success audit records.
- Ticket writes stage validated arguments; injected approval commands and fields are denied.
- Invalid enums and oversized tool pages are rejected.
- Customer tool catalogs hide the staff update operation.
- Missing provider credentials return 503 without a network request.

### Integration tests: `AgentIntegrationTests`

These use JWT security, PostgreSQL, and the real Spring AI adapter against a local
scripted OpenAI-compatible server at `/api/v1/chat/completions`. They cover:

- New and continued conversations, persisted history, and message pagination.
- Conversation privacy, including against other ADMIN accounts.
- Correct tool-call/result protocol and success auditing.
- Denied cross-customer order access and forbidden customer ticket updates.
- Duplicate proposal deduplication, confirmation replay, and concurrent confirmations in separate transactions.
- Owner-only decisions, existing cookie CSRF protections, and role and target ownership revalidation.
- Rejected and expired proposals, prompt injection, and authorized staff updates.
- Atomic rollback of a ticket insert when confirmation fails before recording the outcome.
- Busy-conversation rejection and expired-claim recovery.
- Sanitized provider failures and processing-token cleanup.
- Malformed/truncated responses, upstream rate limits, and unsupported tool types.
- Provider reasoning fields being excluded from follow-up requests and public replies.
- Tool-round limits and final-request tool disabling.
- Request validation and unauthenticated endpoint rejection.
- Provider failure after proposal staging leaves no published approvals and no ticket.

React Testing Library tests cover structured card rendering and both decision
requests, including the CSRF header and exact 64-bit target IDs.

`AgentChatModelAdapterTests` also checks that a stalled response body returns
HTTP 504 without retrying.

A separate live smoke test used OpenRouter's `openrouter/free` model identifier
with a synthetic prompt, one synthetic tool schema, and a fabricated tool
result. It received the expected function call and arguments, then submitted
the tool result and received a final text answer. No conversation data or
business services were used. This confirms the round trip for the route
selected during the test; it does not establish compatibility across all
routes or models. Direct DeepSeek was not tested live.

To rerun with a configured disposable PostgreSQL database:

```powershell
.\mvnw.cmd -B -ntp verify
```

To run only the agent tests against that database:

```powershell
.\mvnw.cmd -B -ntp "-Dtest=AgentChatModelAdapterTests,AgentToolExecutorTests,AgentIntegrationTests" test
```

Use a disposable database with `DB_DDL_AUTO=create-drop` for verification; these
settings create and drop the application schema. The local provider stub supplies
its own test URL and dummy key, so real provider credentials are not needed.

## 11. Current boundaries

- The optional [RAG knowledge base](knowledge-base.md) adds section-aware Markdown
  ingestion and audited `search_knowledge` retrieval. The
  [policy router](architecture/agent-orchestration.md#2-policy-routing-and-bounded-tool-calling)
  can dispatch search before the general tool loop. Isolated synthesis validates
  source citations; citation-bearing replies do not enter later tool-enabled prompts.
- Chat is synchronous; streaming/SSE is not implemented.
- Ticket and order operations are limited to the documented tools.
- No conversation deletion, renaming, title generation, search, or sharing was added.
- Intermediate tool transcripts and provider reasoning are not stored in message history.
- Tool audits are associated with users, not linked to conversations by a new foreign key.
- Idempotency is scoped to one approval UUID. Separate chat turns can propose
  the same action again and each requires confirmation. Confirming uses current
  ticket state; proposals are not conditional on the ticket version seen during chat.
- Stale claims use the configured recovery interval; this is not a durable background
  job runner that automatically resumes requests after a process restart.
- Live use requires a key for the configured provider and a model that supports function calling.
