# AgentOps agent orchestration

[Project README](../../README.md) · [System design](system-design.md) · [Database design](database-design.md) · [Deployment](deployment.md)

See the [threat model](../security/threat-model.md) for provider trust boundaries and [security controls](../security/security-controls.md) for approval and MCP enforcement.

[`AgentServiceImpl`](../../src/main/java/com/AgentOps/services/servicesImp/AgentServiceImpl.java) owns the synchronous turn. Spring AI's [`AgentChatModelAdapter`](../../src/main/java/com/AgentOps/agent/AgentChatModelAdapter.java) sends tool schemas, not callbacks or executable services. The provider can choose text, propose a function name and arguments, or synthesize a policy answer. The backend chooses which schemas to expose, whether a returned call is valid, what data it may read, and when a write may commit.

## 1. Authenticated assistant request

```mermaid
sequenceDiagram
    actor User as Workspace user
    participant Security as Spring Security
    participant API as AgentController / AgentServiceImpl
    participant Store as ConversationStore
    participant DB as PostgreSQL

    User->>Security: POST /agent/chat with message and optional conversation ID
    Security->>Security: Apply cookie CSRF rule and validate JWT signature and claims
    opt Request reaches session validation
        Security->>DB: Check session, subject, expiry, revocation and current role
    end
    alt Authentication or CSRF check fails
        Security-->>User: Reject request
    else Authorized request
        Security->>API: Forward principal and validated request
        API->>API: Require configured chat provider
        API->>Store: Begin turn for authenticated user
        Store->>DB: Create conversation or lock the owned conversation
        alt Existing conversation is missing, foreign or busy
            Store-->>API: Not found or conflict
            API-->>User: Problem Details response
        else Turn claimed
            Store->>DB: Set lease, save user message and load recent history
            DB-->>Store: Commit begin transaction
            Store-->>API: Turn token and bounded history
            Note over API,DB: Provider calls run after this commit
        end
    end
```

The [REST security chain](../../src/main/java/com/AgentOps/security/SecurityConfig.java) resolves the Bearer header or access cookie. [`ConversationStore`](../../src/main/java/com/AgentOps/agent/ConversationStore.java) limits prior messages by configured count and a character budget, skips internal assistant drafts, and substitutes a neutral placeholder for replies containing citation snapshots. The lease token is checked before provider/tool work and checked again under lock when publishing. An active lease causes HTTP 409; a stale lease can be reclaimed without letting the superseded turn publish a reply.

## 2. Policy routing and bounded tool calling

```mermaid
flowchart TD
    current["Current turn and up to four prior customer messages"]
    current --> route["Tool-free routing completion"]
    route --> valid{"Java validates the decision"}
    valid -->|Invalid| error["Fail the turn before dispatch"]
    valid -->|Clarify| clarify["Save clarification without tools"]
    valid -->|Policy| retrieval["Run audited retrieval for up to three standalone topics"]
    valid -->|General| loop["Enter bounded chat and business tool loop"]
    loop -->|Optional knowledge search| retrieval
    retrieval --> answer["Answer from evidence or abstain; publish no proposals"]
```

[`PolicyRouter`](../../src/main/java/com/AgentOps/agent/PolicyRouter.java) receives the current user message and up to four bounded prior user messages, without assistant replies or tool results. It asks for a structured decision without tools. The model can resolve follow-ups and is instructed to prioritize policy for mixed policy/action requests. Java validates the shape and bounds of the response; classification and rewritten queries remain model-dependent.

The general path uses the following loop:

```mermaid
sequenceDiagram
    participant Agent as AgentServiceImpl
    participant Model as Spring AI adapter / chat provider
    participant Tools as AgentToolExecutor
    participant Domain as Domain services
    participant Store as ConversationStore

    loop Until final text, knowledge branch, or a configured limit
        Agent->>Model: Instructions, owned context and allowed schemas
        Model-->>Agent: Validated text or function requests
        alt Final text
            Agent->>Store: Commit reply and any staged proposals
        else Knowledge search requested
            Note over Agent,Tools: Route to isolated knowledge flow and end this turn
        else Business tools requested within limits
            loop For each new call ID
                Agent->>Tools: Dispatch as the authenticated user
                Tools->>Tools: Validate registered name and JSON arguments
                Tools->>Domain: Read visible records or check proposed change
                Domain-->>Tools: Authorized result or validation outcome
                Tools-->>Agent: Audited tool result and optional staged data
            end
            Note over Agent,Model: The next round receives bounded tool results
        end
    end
```

The [executor](../../src/main/java/com/AgentOps/agent/AgentToolExecutor.java) rejects unknown names, invalid values, and properties outside the schema. The model cannot pick a principal or bypass service checks by inventing an ID. A denied call returns a bounded error result. The adapter validates function-call structure and finish reasons; the orchestrator rejects reused call IDs and enforces total call and round limits. At the final round the backend withholds schemas and requests text only. Business tool protocol messages are used within the turn and are not stored as conversation messages.

Chat can read orders and tickets, stage `create_ticket` and staff-only `update_ticket`, and use `offer_ticket_help` to verify an order and category for a UI choice without creating a ticket. `search_knowledge` is advertised only when enabled. A successful write-tool result means validation and staging succeeded, not that the ticket has changed.

## 3. Knowledge document ingestion

```mermaid
sequenceDiagram
    actor Admin as Administrator
    participant API as KnowledgeController
    participant Knowledge as KnowledgeService
    participant Gemini as Gemini embedding API
    participant DB as PostgreSQL and PgVectorStore

    Admin->>API: Multipart upload or versioned replacement
    API->>Knowledge: Authorized file, source and category
    Knowledge->>DB: Check version if replacing and check for duplicates
    alt Markdown
        Knowledge->>Knowledge: Split at section headings outside code fences
    else Text PDF
        Knowledge->>Knowledge: Extract and split by page
    end
    Knowledge->>Knowledge: Normalize and window oversized sections or pages
    loop Batches of up to 16 chunks
        Knowledge->>Gemini: Chunk text for embedding
        Gemini-->>Knowledge: Embedding vectors
        Knowledge->>Knowledge: Validate count, dimensions and values
    end
    Knowledge->>DB: Begin write transaction
    alt New document
        Knowledge->>DB: Insert version 1 and metadata
    else Replacement
        Knowledge->>DB: Update matching version and remove old chunks
    end
    Knowledge->>DB: Upsert embedded chunks and commit together
    Knowledge-->>Admin: Saved document metadata
```

[`KnowledgeExtraction`](../../src/main/java/com/AgentOps/knowledge/KnowledgeExtraction.java) retains PDF page numbers and splits Markdown at ATX headings (`#` through `######`), keeping the title and opening prose with the first section. The 900-character window and 120-character overlap stay within a section or page. Existing stored chunks keep their original boundaries until replaced. Extraction and external embeddings happen before the write transaction. Invalid vectors or provider failure publish no document version; the final SQL version predicate and uniqueness constraints still apply if state changes during embedding. See the [knowledge guide](../knowledge-base.md).

## 4. Generative RAG and citation validation

```mermaid
sequenceDiagram
    participant Agent as AgentServiceImpl
    participant Tools as Executor / KnowledgeService
    participant Gemini as Gemini embedding API
    participant DB as PostgreSQL and pgvector
    participant Answer as KnowledgeAnswerGenerator
    participant Chat as Chat provider
    participant Store as ConversationStore

    Note over Agent,Tools: Policy uses validated standalone topics. General fallback uses the current message.
    loop Each allowed search until a topic has no usable passages
        Agent->>Tools: Dispatch audited search for the topic
        Tools->>DB: Check for a compatible embedding space
        opt Compatible index exists
            Tools->>Gemini: Embed the bounded question
            Gemini-->>Tools: Query vector
            Tools->>DB: Search by cosine similarity with embedding space filter
            DB-->>Tools: Top matches and document metadata
        end
        Tools-->>Agent: Usable passages, if any
    end
    Agent->>Answer: Questions and deduplicated passages, or empty evidence
    alt Knowledge disabled, budget insufficient, or a required topic had no usable passages
        Answer-->>Agent: Insufficient-evidence response
    else Usable passages
        Answer->>Chat: Tool-free request with questions and temporary source IDs
        Chat-->>Answer: Structured claims, source IDs and quotes, or abstention
        Answer->>Answer: Validate structure, source IDs and verbatim quotes
        Answer-->>Agent: Validated answer, abstention or sourced excerpts
    end
    Agent->>Store: Persist reply and citation snapshots, with no proposals
```

- **Isolation within the turn:** A policy route bypasses business tools and discards partial evidence if a required topic has no usable matches. When a general-path batch includes `search_knowledge`, the orchestrator takes the first such call instead of its siblings. Earlier proposals or ticket-help offers are discarded. Retrieved passages never enter the business-chat prompt.
- **Isolation at the provider:** [`KnowledgeAnswerGenerator`](../../src/main/java/com/AgentOps/knowledge/KnowledgeAnswerGenerator.java) supplies trusted system instructions and a separate JSON user message containing the resolved question text (or the current message for fallback) and passages labeled with temporary IDs. It sends no prior turns, business records, source metadata, tool definitions or callbacks. A returned tool call invalidates the synthesis.
- **Validation and storage:** Each claim needs a retrieved source and a verbatim supporting quote. Java numbers sources in first-use order, escapes generated claim text for Markdown, and snapshots citation metadata and evidence. A valid response may explicitly abstain for insufficient or conflicting evidence. Provenance checks cannot prove that a claim follows from a quote or that retrieval found all conflicting evidence.
- **Isolation across turns:** If a stored assistant message contains citations, later tool-enabled prompts receive a fixed placeholder instead of the answer or excerpts. Abstention without citations uses backend-controlled text. Users can still submit arbitrary text in a future prompt; tool validation and authorization remain the controls for those requests.

## 5. Ticket proposal and human approval

```mermaid
sequenceDiagram
    actor User as Conversation owner
    participant Agent as AgentServiceImpl / ConversationStore
    participant Tools as AgentToolExecutor
    participant Approval as AgentApprovalService
    participant Ticket as TicketService
    participant DB as PostgreSQL

    Agent->>Tools: Process create_ticket or update_ticket
    Tools->>Ticket: Validate role, target and requested fields
    Ticket-->>Tools: Proposal eligible
    Tools-->>Agent: Awaiting confirmation and canonical action
    Agent->>Approval: Publish proposals with completed reply
    Approval->>DB: Store pending UUID and expiry in reply transaction
    Agent-->>User: Reply and exact proposal card
    User->>Approval: Confirm or reject via authenticated REST endpoint
    Approval->>DB: Lock approval for requester and conversation owner
    alt Pending, unexpired confirmation
        Approval->>Ticket: Recheck current permissions and execute saved arguments
        Ticket->>DB: Insert or update ticket in decision transaction
        Approval->>DB: Commit approved decision and result ID with ticket write
    else Pending rejection or expired proposal
        Approval->>DB: Commit rejected or expired decision without ticket write
    end
    Approval-->>User: Recorded outcome
```

The [`AgentController`](../../src/main/java/com/AgentOps/controllers/AgentController.java) exposes confirm and reject; neither is a model tool. The 15-minute expiry starts when the proposal is published, and ownership and expiry are checked on decision. If the user chooses to prepare a draft from a ticket-help offer, the draft endpoint locks the conversation, checks its latest assistant offer and order access, and publishes a new confirmation card without a provider call. Direct authorized ticket REST writes are outside this protocol.

## 6. Repeated confirmation and persistent idempotency

```mermaid
sequenceDiagram
    actor User as Conversation owner
    participant First as First confirm request
    participant Retry as Second confirm request
    participant DB as PostgreSQL

    User->>First: Confirm approval UUID
    First->>DB: Lock owned pending approval
    User->>Retry: Confirm the same UUID concurrently
    Retry->>DB: Request same row lock and wait for transaction
    First->>DB: Write ticket and save decision plus ticket ID
    First->>DB: Commit and release lock
    DB-->>Retry: Acquire lock and read terminal decision
    Retry-->>User: Return stored outcome and result ID without another write
```

If the first transaction rolls back, waiting or later requests see a pending approval and may try again if it is still eligible. If the first transaction committed but the HTTP response was lost, a retry reads the persisted receipt. The first committed decision wins even if a later request asks for the opposite decision. Separate UUIDs are separate requests. See [Database design](database-design.md#persistent-idempotency) for keys and transaction boundaries.

## 7. Provider failure and fallback

```mermaid
sequenceDiagram
    participant Agent as AgentServiceImpl
    participant Model as Chat provider via adapter
    participant Answer as KnowledgeAnswerGenerator
    participant Store as ConversationStore
    actor User as Workspace user

    alt Main chat completion fails after the turn starts
        Agent->>Model: Request a round
        Model--xAgent: Timeout, upstream error or invalid model response
        Agent->>Store: Release the matching turn claim in finally
        Agent-->>User: Sanitized Problem Details response
    else Main chat returns an internal planning draft and then final text
        Agent->>Model: One corrective completion
        Model-->>Agent: Final text
        Note over Agent,Store: If final text is still a draft, use fixed backend text
        Agent->>Store: Save safe reply and any eligible proposals or verified offer
        Agent-->>User: Reply
    else Knowledge synthesis fails with retrieved evidence available
        Agent->>Answer: Generate from retrieved passages
        Answer->>Model: Request structured answer with tools disabled
        Model--xAnswer: Failure, malformed output or invalid references
        Answer-->>Agent: Extractive fallback with retrieved sources
        Agent->>Store: Save fallback reply and citations without proposals
        Agent-->>User: Sourced excerpts
    end
```

A missing chat key fails before a turn begins (HTTP 503). Upstream rate limits also map to 503, malformed replies to 502, and client-side provider timeouts to 504. A failed routing request releases the turn claim without dispatching tools. An error before reply publication can leave the user message and tool audits without publishing the reply or proposals. The transport does not retry failed requests automatically; the internal-draft correction is an orchestration branch, and a valid tool request from that completion can rejoin normal dispatch. If query embedding or vector retrieval fails, the executor records a failed tool outcome with no passages, and chat takes the insufficient-evidence path; ingestion reports failure rather than committing partial data. Extractive fallback applies when lookup succeeded and synthesis failed its checks.

## 8. Authenticated read-only MCP execution

```mermaid
sequenceDiagram
    actor Client as Local MCP client
    participant Security as MCP security chain
    participant MCP as Stateless MCP server
    participant Tools as AgentToolExecutor
    participant Services as Domain or knowledge service
    participant DB as PostgreSQL

    loop Each HTTP request
        Client->>Security: POST /mcp with JSON-RPC and Bearer access JWT
        Security->>DB: Validate current session and role
        Security->>MCP: Forward authorized, validated request
        alt Initialization or tools/list
            MCP-->>Client: Capabilities or read-only tool catalog
        else tools/call for a registered read tool
            MCP->>Tools: Validate arguments and dispatch as request principal
            Tools->>Services: Scoped order or ticket read, or knowledge retrieval
            Services-->>Tools: Result or error
            Tools->>DB: Persist audited tool outcome
            Tools-->>MCP: Structured tool result
            MCP-->>Client: Redacted data or sanitized tool error
        end
    end
```

[`McpSecurityConfig`](../../src/main/java/com/AgentOps/security/McpSecurityConfig.java) returns 404 when disabled and otherwise checks Host/Origin, authentication, method, content type and payload bounds. [`McpToolsConfiguration`](../../src/main/java/com/AgentOps/mcp/McpToolsConfiguration.java) uses a separate read-only catalog: `get_order`, `list_orders`, `get_ticket`, `list_tickets` and `search_knowledge`. The MCP ticket list excludes customer and assignee filters and strips those IDs from returned records. Knowledge search remains discoverable when knowledge is disabled; invoking it then returns a sanitized tool error. When enabled, it may call Gemini and returns untrusted excerpts without chat completion, conversation or approval state. Tool errors can appear inside successful HTTP responses. Read the [MCP guide](../mcp.md) for protocol and client setup.

## Verification

[`AgentIntegrationTests`](../../src/test/java/com/AgentOps/AgentIntegrationTests.java) covers conversation claims, tool limits, approval replay and rollback, citation validation, fallback, and isolation. [`McpIntegrationTests`](../../src/test/java/com/AgentOps/McpIntegrationTests.java) covers authentication, discovery, read-only dispatch, ownership and knowledge response shaping. See the [agent implementation record](../AI_AGENT_IMPLEMENTATION.md) for API examples and [AI evaluation](../ai-evaluation.md) for deterministic fixtures and optional live verification.
