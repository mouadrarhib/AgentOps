# ADR 004 — PostgreSQL with pgvector

**Status:** Accepted — implemented. Commit `0d99403` and the [knowledge guide](../knowledge-base.md) record the addition of pgvector to the existing PostgreSQL design. The storage alternatives below are retrospective.

## Context and problem

Policy retrieval needs vector similarity and versioned provenance alongside relational support state. Replacing a document must not leave its metadata out of sync with its chunks.

## Decision

Use PostgreSQL 18 for business data and optional knowledge tables. Use `vector(768)` with a cosine HNSW index and an embedding-space filter. Write metadata and chunks in one transaction, with embeddings computed first. A generated document FK and cascade bind chunks to the current document; message citations are historical JSONB snapshots.

## Alternatives considered (retrospective)

- A dedicated vector service: independent scaling and retrieval tuning, at the cost of another privilege boundary and cross-store versioning or recovery.
- PostgreSQL lexical search alone: fewer dependencies and useful exact matching, without the current semantic embedding path.

## Advantages and disadvantages

One store supports transactional replacement, deletion and local reproducibility. The vector index and transactional workload share the database. Embedding changes require re-indexing and the extension must be available and enabled separately from Hibernate.

## Security and operational implications

The database contains support records, derived policy text, embeddings and citation snapshots. Current knowledge access is shared among authenticated users. Deleting live chunks does not erase previously saved citation evidence.

## Consequences and reconsideration

Reconsider if measured workload contention or required isolation, retrieval behavior, or retention cannot be met with the current store. Benchmark against representative workloads before splitting storage. Managed schema setup still needs a complete migration baseline.

**Evidence:** [V006 SQL](../../src/main/resources/db/migration/V006__knowledge_base.sql), [KnowledgeService](../../src/main/java/com/AgentOps/knowledge/KnowledgeService.java), [KnowledgeConfiguration](../../src/main/java/com/AgentOps/knowledge/KnowledgeConfiguration.java), and [AgentIntegrationTests](../../src/test/java/com/AgentOps/AgentIntegrationTests.java) for versioning, deduplication, deletion and invalid vectors.
