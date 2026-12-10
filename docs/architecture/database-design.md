# AgentOps database design

[Project README](../../README.md) · [System design](system-design.md) · [Agent orchestration](agent-orchestration.md) · [Deployment](deployment.md)

PostgreSQL 18 stores both operational data and the optional policy index. Operational tables are mapped with Spring Data JPA and Hibernate. `KnowledgeService` writes document metadata through `JdbcTemplate` and uses Spring AI `PgVectorStore` for chunk upserts and vector queries. The diagrams show mapped and declared relationships, not inferred joins between similarly named IDs.

## Operational entity relationships

Regular entities inherit a `bigint` identity primary key from [`BaseEntity`](../../src/main/java/com/AgentOps/entities/BaseEntity.java). Active agent proposals use a generated UUID. The ERD shows keys and selected columns; `0..many` on the child side does not imply a minimum record count for a parent.

```mermaid
erDiagram
    users ||..o{ auth_sessions : owns
    users ||..o{ orders : customer
    users ||..o{ tickets : customer
    users |o..o{ tickets : assignee
    orders ||..o{ tickets : concerns
    users ||..o{ conversations : owns
    conversations ||..o{ messages : contains
    users ||..o{ tool_audit : actor
    users ||..o{ agent_approvals : requester
    conversations ||..o{ agent_approvals : scopes
    messages ||..o{ agent_approvals : publishes
    users ||..o{ approvals : requester
    users |o..o{ approvals : approver

    users {
        bigint id PK
        varchar email UK
        varchar password_hash
        varchar role
    }
    auth_sessions {
        bigint id PK
        bigint user_id FK
        varchar refresh_token_hash UK
        timestamptz expires_at
        boolean revoked
    }
    orders {
        bigint id PK
        bigint customer_id FK
        varchar reference UK
        varchar status
    }
    tickets {
        bigint id PK
        bigint order_id FK
        bigint customer_id FK
        bigint assigned_to_id FK "nullable"
        varchar category
        varchar status
        varchar priority
        bigint version
    }
    conversations {
        bigint id PK
        bigint user_id FK
        varchar processing_token "nullable"
        timestamptz processing_started_at "nullable"
    }
    messages {
        bigint id PK
        bigint conversation_id FK
        varchar role
        text content
        bigint ticket_help_order_id "nullable scalar"
        varchar ticket_help_category "nullable"
        jsonb knowledge_citations "nullable snapshot"
    }
    tool_audit {
        bigint id PK
        bigint user_id FK
        varchar tool_name
        text arguments_summary
        varchar result_status
    }
    agent_approvals {
        uuid id PK
        bigint requested_by FK
        bigint conversation_id FK
        bigint reply_id FK
        varchar action_type
        varchar arguments
        varchar status
        timestamptz expires_at
        timestamptz decided_at "nullable"
        bigint result_ticket_id "nullable receipt"
    }
    approvals {
        bigint id PK
        bigint requested_by FK
        bigint approved_by FK "nullable"
        bigint target_id "scalar"
        varchar action_type
        varchar status
    }
```

| Data | Constraints and declared indexes |
| --- | --- |
| [`users`](../../src/main/java/com/AgentOps/entities/User.java) | Required, unique `email` (up to 254 characters), password hash and role. The service normalizes email and repositories support case-insensitive lookups; the mapping declares uniqueness on the column, not a `lower(email)` index. |
| [`auth_sessions`](../../src/main/java/com/AgentOps/entities/AuthSession.java) | Required `user_id` with database cascade on user deletion, index `idx_auth_sessions_user_id`, and required unique 64-character SHA-256 refresh-secret hash. Includes creation time, fixed expiry and revocation flag. |
| [`orders`](../../src/main/java/com/AgentOps/entities/Order.java) | Required customer FK, `idx_orders_customer_id`, and a required unique `reference` generated in PostgreSQL from a UUID-derived value prefixed with `ORD-`. The order service checks that the owner is a customer. |
| [`tickets`](../../src/main/java/com/AgentOps/entities/Ticket.java) | Required order and customer FKs; optional assignee FK. Mapped indexes: `idx_tickets_order_id`, `idx_tickets_customer_id`, `idx_tickets_assigned_to`. `priority` defaults to `NORMAL`; the optimistic `version` defaults to `0`. The service copies the customer from the selected order and checks that any assignee is staff. These last two business rules are not composite FK constraints. |
| [`conversations`](../../src/main/java/com/AgentOps/entities/Conversation.java), [`messages`](../../src/main/java/com/AgentOps/entities/Message.java) | Required owner and parent references respectively, indexed by `idx_conversations_user_id` and `idx_messages_conversation_id`. Messages store role, text, and creation time. Ticket-help fields and citation JSONB are optional. `ticket_help_order_id` is a scalar, so draft preparation validates the order again. |
| [`tool_audit`](../../src/main/java/com/AgentOps/entities/ToolAudit.java) | Required actor, tool name, argument summary, outcome, and timestamp. No mapped link to a conversation, message, approval, or ticket. Knowledge search summaries omit the raw query; invalid arguments can be summarized without storing their input. |
| [`agent_approvals`](../../src/main/java/com/AgentOps/entities/AgentApproval.java) | Required requester, conversation and publishing reply. `uq_agent_approval_proposal` is unique on `(reply_id, action_type, arguments)`. `result_ticket_id` is a historical receipt with no FK. [V001](../../src/main/resources/db/migration/V001__agent_approvals.sql) explicitly checks action and status values, that `arguments` parses to a JSON object, and consistency of status, decision time, and result ID. The same set of checks should not be assumed for a Hibernate-generated schema. |
| [`approvals`](../../src/main/java/com/AgentOps/entities/Approval.java) | Separately mapped, dormant approval entity. `requested_by` is required, `approved_by` is optional, and `target_id` is a scalar with no FK. Chat uses `agent_approvals`. |

Foreign keys alone do not enforce that an approval requester owns the conversation or that the reply belongs to it. The service constructs those references from the saved reply, and the decision query checks both requester and conversation owner. The owner cannot be supplied by the model. See [`AgentApprovalRepository`](../../src/main/java/com/AgentOps/repositories/AgentApprovalRepository.java).

## Knowledge storage

```mermaid
erDiagram
    knowledge_documents ||..o{ knowledge_chunks : contains

    knowledge_documents {
        uuid id PK
        varchar document_name "unique expression index on lower name"
        varchar source
        varchar category
        int version
        varchar content_hash UK
        varchar embedding_space
        int chunk_count
        timestamptz updated_at
    }
    knowledge_chunks {
        uuid id PK
        text content
        jsonb metadata
        vector embedding "768 dimensions"
        uuid document_id FK "stored generated column"
    }
```

- [V006](../../src/main/resources/db/migration/V006__knowledge_base.sql) creates extension `vector`, the two tables, and the required indexes. `knowledge_documents` requires `version >= 1` and `chunk_count > 0`. `content_hash` is a unique digest of the original bytes; `knowledge_documents_name_idx` uniquely indexes `lower(document_name)`. `updated_at` defaults to the database timestamp. Original upload bytes are not retained.
- `knowledge_chunks.document_id` is computed from `metadata.documentId`, must be non-null and references the document with `ON DELETE CASCADE`. `knowledge_chunks_document_idx` indexes that FK. `knowledge_chunks_embedding_idx` is an HNSW index using `vector_cosine_ops` on `vector(768)`. The service filters retrieval by the configured embedding space and applies similarity and minimum-match thresholds. The database relationship permits zero chunks per document; ingestion commits a nonempty set of chunks with the document row.
- Chunk metadata contains document ID, name, source, category, version, chunk ordinal, embedding space and optional PDF page. [`KnowledgeCitation`](../../src/main/java/com/AgentOps/dto/response/KnowledgeCitation.java) snapshots document metadata, excerpt and any supporting quotes into `messages.knowledge_citations`. There is no FK from citation JSON into the live index, so older replies retain their cited evidence after replacement or deletion.
- Markdown section boundaries are chosen at extraction time. The existing storage schema is unchanged; replace a previously indexed Markdown document to apply section-aware chunking. See [ingestion and retrieval](../knowledge-base.md#ingestion-and-retrieval).

## Transactions and concurrency control

| Operation | Transaction and conflict rule |
| --- | --- |
| Registration, login, and profile changes | Registration commits the user and session together. Login and profile update use pessimistic user lookups; a password change revokes that user's sessions in the same transaction. [`AuthServiceImpl`](../../src/main/java/com/AgentOps/services/servicesImp/AuthServiceImpl.java) handles the normalized-email uniqueness race as a conflict. |
| Refresh and logout | [`AuthSessionServiceImpl`](../../src/main/java/com/AgentOps/services/servicesImp/AuthSessionServiceImpl.java) locks the session by ID. Refresh verifies the current digest, expiry and revocation state before replacing the digest without extending the session lifetime. A concurrent reuse of the old secret fails after rotation. Logout checks ownership and sets `revoked`. |
| Assistant turn | [`ConversationStore`](../../src/main/java/com/AgentOps/agent/ConversationStore.java) claims the owner-scoped conversation with a pessimistic lock, saves the user message, then commits before making provider calls. The lease token fences a superseded turn. Reply, citation snapshots, proposals and lease release commit together; failure cleanup clears only a matching token. Tool audits can survive a failed turn because they are written separately. |
| Approval decision | [`AgentApprovalService`](../../src/main/java/com/AgentOps/services/AgentApprovalService.java) locks the owner-scoped approval, checks status and expiry under the lock, and rechecks permissions before a pending confirmation. The ticket service joins the transaction. An error rolls back both the ticket mutation and decision. |
| Ticket update | The mapped `@Version` column provides optimistic concurrency control for updates to the same ticket, including from different approval IDs. The [exception handler](../../src/main/java/com/AgentOps/exceptions/GlobalExceptionHandler.java) maps optimistic-lock failures to a conflict response. |
| Knowledge replacement and deletion | [`KnowledgeService`](../../src/main/java/com/AgentOps/knowledge/KnowledgeService.java) embeds before the write transaction. Replacement uses `WHERE id = ? AND version = ?`, increments the version, removes old chunks and upserts new ones in one transaction. Deletion uses the same version predicate and database cascade. A stale revision is rejected; uniqueness constraints cover races after preflight checks. |

### Persistent idempotency

The saved approval UUID is the idempotency key. The first committed decision makes that row terminal, and subsequent authorized confirm or reject requests return its stored status and result ID. An expired pending row is displayed as expired and written as `EXPIRED` when decided; there is no expiry worker. The approval row and receipt survive process restarts. Deduplicating canonical proposals within a reply is separate from replaying a decision: a new reply can produce a new approval for the same action. Direct REST writes and general chat submissions do not share this guarantee.

## Schema initialization and upgrades

[`application.yml`](../../src/main/resources/application.yml) defaults to `DB_DDL_AUTO=none`. Compose and the local template use `update` for development; integration tests use disposable schema setup. The checked-in SQL is operator-run and incremental. The migrations are not a fresh-schema bootstrap and the app does not run them at startup. In particular, V001 creates the proposal table against existing user, conversation and message tables; it does not create the conversation lease columns or the mapped conversation/message indexes.

| Script | Change |
| --- | --- |
| [V001 — approvals](../../src/main/resources/db/migration/V001__agent_approvals.sql) | Creates `agent_approvals` with its explicit checks and uniqueness constraint. |
| [V002 — order references](../../src/main/resources/db/migration/V002__order_references.sql) | Adds the unique order reference with a PostgreSQL default for existing and future orders. |
| [V003 — ticket help offers](../../src/main/resources/db/migration/V003__ticket_help_offers.sql) | Adds nullable `messages.ticket_help_order_id`. |
| [V004 — ticket help category](../../src/main/resources/db/migration/V004__ticket_help_category.sql) | Adds nullable `messages.ticket_help_category` with an explicit allowed-value check. Old offers without a category fall back to `OTHER` when used. |
| [V005 — citation snapshots](../../src/main/resources/db/migration/V005__knowledge_citations.sql) | Adds `messages.knowledge_citations` if absent; the mapped column applies even with knowledge disabled. |
| [V006 — knowledge](../../src/main/resources/db/migration/V006__knowledge_base.sql) | Enables pgvector and creates the document/chunk index schema. Apply before enabling knowledge. |

Use the [knowledge setup guide](../knowledge-base.md#run-locally) for the local commands. For an existing managed schema, verify required columns and indexes against the mappings, track applied scripts and apply only pending changes. There is no checked-in complete baseline or automatic migration runner.
