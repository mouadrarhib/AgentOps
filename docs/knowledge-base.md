# Knowledge base

AgentOps uses the knowledge base to answer questions about published company
policies and FAQs. It is optional and uses the same PostgreSQL 18 database as
the app. OpenRouter handles chat, tool selection, and knowledge synthesis; Spring AI's Gemini
embedding model and `PgVectorStore` handle the knowledge index.

## Ingestion and retrieval

1. An administrator uploads a text-based PDF or UTF-8 Markdown file with a
   source label and category. AgentOps accepts files up to 5 MiB, rejects
   encrypted PDFs, and caps extraction at 120 PDF pages and 120 chunks.
   PDFs split by page and retain page numbers. Markdown recognizes `#`–`######`
   headings outside fenced code blocks, keeping the title and opening prose with
   the first section. The 900-character limit and 120-character overlap apply
   within an oversized section or page; overlap does not cross sections. Use
   self-contained sections with explicit time anchors and conditions. Setext
   headings (underlined with `=` or `-`) do not start a new chunk.
2. Spring AI requests 768-dimensional embeddings in batches of up to 16. The
   app checks the count, dimensions, finiteness, and nonzero magnitude before
   writing any data. PostgreSQL uniqueness constraints prevent duplicate bytes
   (SHA-256) and filenames (case-insensitive). The service computes embeddings
   outside the write transaction.
3. The document record and all its vectors commit together. Replacement uses
   the displayed version to reject stale writes, increments it, and replaces
   the indexed chunks in one transaction. Deletion also checks the version;
   PostgreSQL cascades the deletion to the vectors. Original files are not
   retained.
4. Chat first requests a structured decision from the model without tools. The
   router sees the current message and up to four prior customer messages; it
   can resolve follow-ups, return up to three standalone policy questions, or
   ask for clarification. A validated policy route makes the backend execute
   read-only `search_knowledge` for each topic within the tool-call budget.
   Ordinary order and ticket turns go through the existing tool loop without
   a knowledge lookup; `search_knowledge` remains available there as a fallback.
   An invalid routing decision fails the turn before any tool can execute.
   PgVectorStore applies the configured cosine threshold, top K and minimum
   match count in the current embedding space. Search is audited without
   storing queries or excerpts in tool audits.
5. If retrieval finds enough passages, AgentOps assigns per-request source IDs
   and makes one isolated call through the existing Spring AI `ChatModel`. The
   prompt has trusted system instructions and a separate JSON user message with
   the standalone questions and deduplicated passages. It contains no conversation history,
   business records, source metadata, tool definitions, or callbacks.
6. The model returns short claims with source IDs and verbatim supporting
   quotes, or reports insufficient or conflicting evidence. The server checks
   that each claim cites at least one actual retrieved source and that every
   quote occurs in the referenced passage. It assigns public citation numbers
   by first use, then saves the original database citation records with the
   answer. Sources are collapsed by default; expand one to see its verified
   supporting quotes, with the full passage available on demand. Older and
   fallback citations still show the excerpt directly. Source, category,
   version, passage, and PDF page (when available) remain visible.
   Existing citation snapshots still work and remain visible to the conversation
   owner after a document is changed or deleted. No migration is required.

An unresolved policy follow-up gets a clarification prompt without retrieval.
A policy route skips generation when knowledge is disabled, the tool-call
budget cannot cover all topics, or any required topic yields no usable passages.
A valid abstention reports that the evidence is insufficient or conflicting without
presenting it as policy. If the generation provider
fails, returns a tool call, or returns malformed or unverifiable citations,
AgentOps shows the retrieved passages with their sources instead. There is no
generation retry or second verification call.

Knowledge generation cannot run a business tool, and a knowledge turn never
publishes a pending ticket proposal, including proposals staged in earlier tool
rounds of that turn. The evidence and generated knowledge answers are excluded
from future tool-enabled prompts. Ask a separate question to perform a ticket
action. Existing approvals, ownership checks, and replay behavior are unchanged.

The library is shared by all authenticated chat users. Only upload material
those users may see. Text and questions go to the embedding provider, and
retrieved passages and resolved question text also go to the configured OpenRouter
route for synthesis. Check the route’s data policy before using real content.
Citation checks verify provenance, not whether the paraphrase logically follows
from the quote. Routing and contradiction detection are model-assisted: a valid
but incorrect routing decision can still miss a policy intent, and short
follow-ups may need the topic restated. The routing decision adds one chat
request per turn. Grounded answers still depend on matches above `0.68`;
see the [Northstar live check](evidence/ai-evaluation.md#northstar-demo-policy-routing-and-segmentation)
for an example of a correctly routed query that still abstained.
Image-only PDFs require OCR before upload.

### Re-index the Northstar demo policy

Existing indexed documents retain their original chunk boundaries until replaced.
In the demo workspace, use a backend build with section-aware ingestion.
As an administrator, verify the original `returns-and-exchanges.md` row
and use **Replace** with the [updated file](samples/returns-and-exchanges.md),
keeping the row's source and category. Verify the same document ID has the
next version and three chunks. No reset or delivery FAQ replacement is needed.
If embedding fails or the displayed version is stale, the existing document
remains indexed. Previously saved citations retain their versioned excerpts.

## Embedding provider

**Recommended for a local demo:** Gemini Developer API `gemini-embedding-001`,
using a free-tier project and fictional documents. [Google's embedding
documentation](https://ai.google.dev/gemini-api/docs/embeddings) recommends
768 as one of its reduced dimensions. The [Spring AI Google GenAI
adapter](https://docs.spring.io/spring-ai/reference/api/embeddings/google-genai-embeddings-text.html)
requests that dimension. `vector(768)` with cosine HNSW is within
[pgvector's 2,000-dimension limit for `vector` indexes](https://github.com/pgvector/pgvector#indexing).
Cosine distance is independent of vector magnitude.

[Google's pricing page](https://ai.google.dev/gemini-api/docs/pricing#gemini-embedding)
lists free standard requests and states that free-tier data may be used to
improve its products. Quotas and regional availability vary. Do not use real
customer data in that project. A different embedding model, even with the
same dimensions, requires re-embedding the corpus: replace each document
after switching, and the search automatically excludes chunks indexed with
the former model. Integration tests exercise the real database with
deterministic embeddings; the Northstar live check used Gemini.

An alternative is [Voyage AI](https://docs.voyageai.com/docs/pricing), which
documents a free token allowance for eligible models and then usage charges.
[Mistral Embed](https://docs.mistral.ai/capabilities/embeddings/) is also
supported by Spring AI and uses 1024 dimensions. Both would require a
different Spring AI embedding bean, a reviewed data-processing agreement, and
re-indexing. This implementation provisions neither option and does not
enable billing.

| Environment variable | Default | Use |
| --- | --- | --- |
| `KNOWLEDGE_ENABLED` | `false` | Enable indexing and expose the search tool to chat. |
| `KNOWLEDGE_EMBEDDING_API_KEY` | empty | Required when enabled. Separate from the OpenRouter key. |
| `KNOWLEDGE_EMBEDDING_MODEL` | `gemini-embedding-001` | Gemini text embedding model accepting 768 output dimensions. |
| `KNOWLEDGE_EMBEDDING_TIMEOUT_SECONDS` | `15` | Per embedding request; no automatic retries. |
| `KNOWLEDGE_TOP_K` | `4` | Maximum passages, 1–8. |
| `KNOWLEDGE_MIN_MATCHES` | `1` | Abstain below this count, at most top K. |
| `KNOWLEDGE_SIMILARITY_THRESHOLD` | `0.68` | Require cosine similarity above this value, at least `0.01` and below `1`. |

## Run locally

1. Set up the backend and frontend following the [README](../README.md). Start
   Compose with `KNOWLEDGE_ENABLED=false` on the first run. On a new local
   database use `DB_DDL_AUTO=update` so Hibernate can create the base tables.
   On an existing database keep the current volume, back it up, and apply the
   pending migrations before deploying the upgraded backend with validation.
   Compose builds PostgreSQL 18 with pgvector on the existing Alpine base;
   the volume and its mount point remain the same.
2. After the base `messages` table exists, apply V005 (nullable citation
   column) and V006 (knowledge tables and `vector` extension). Run V005 even
   on managed deployments with knowledge disabled; V006 is only needed where
   knowledge is enabled. Do not remove volumes. The app does not run migrations
   at startup; the database operator may need to install the extension first.

   ```sh
   docker compose exec -T database sh -c 'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' \
     < src/main/resources/db/migration/V005__knowledge_citations.sql
   docker compose exec -T database sh -c 'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' \
     < src/main/resources/db/migration/V006__knowledge_base.sql
   ```

3. Set the embedding key and `KNOWLEDGE_ENABLED=true` in the ignored `.env`,
   then run `docker compose up -d --build backend`. Keep the existing
   OpenRouter configuration. If running Java on the host with the Compose
   database, use its published port (5433 by default).
4. Sign in as an existing ADMIN and open **Knowledge base**. Registration
   creates customers only. For a disposable demo database, register a dedicated
   user via `/api/auth/register`, then have the database operator grant the
   `ADMIN` role to that exact account. Sign in again to get the updated role.

   ```sql
   UPDATE users SET role = 'ADMIN'
   WHERE email = 'knowledge-demo@example.test' AND role = 'CUSTOMER';
   ```

5. Upload [Returns and exchanges](samples/returns-and-exchanges.md) and
   [Delivery and tracking FAQ](samples/delivery-faq.md) with source
   `Northstar Outfitters demo handbook` and categories `Returns` and `Delivery`.
   Ask the assistant “How long does refund processing take after a refund is
   issued?” If a cited answer is returned, expand the source to check its version
   and quote. Ask “What is the Northstar
   corporate airline mileage policy?” to try an unsupported question. If a
   semantically unrelated passage is returned, raise the similarity threshold
   and verify the demo queries again.
6. In the management page replace a document, verify the incremented version
   in new answers, then delete it. Verify that new searches no longer retrieve
   it while older conversation citations retain the original evidence.

Administrator API: `GET /api/admin/knowledge`, `POST /api/admin/knowledge`,
`PUT /api/admin/knowledge/{id}?version=…` and
`DELETE /api/admin/knowledge/{id}?version=…`. Uploads accept multipart `file`,
`source`, and `category`. Cookie-authenticated writes require `X-XSRF-TOKEN`
through the existing auth flow.

Run `sh ./mvnw -B -ntp verify` with a disposable PostgreSQL 18 database that
has the pgvector extension files installed and allows the test role to create
the extension. The suite sets up its own knowledge schema and sends no
requests to Gemini or OpenRouter. The frontend uses `npm test`, `npm run lint`,
and `npm run build`.

The [live Northstar check](evidence/ai-evaluation.md#northstar-demo-policy-routing-and-segmentation)
records one cited answer and one abstention on the uploaded sample policies.
It does not establish quality across the models that the free router may select.
