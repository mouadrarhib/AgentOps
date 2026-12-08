BEGIN;

CREATE EXTENSION IF NOT EXISTS vector;

CREATE TABLE IF NOT EXISTS knowledge_documents (
    id uuid PRIMARY KEY,
    document_name varchar(200) NOT NULL,
    source varchar(250) NOT NULL,
    category varchar(80) NOT NULL,
    version integer NOT NULL CHECK (version >= 1),
    content_hash varchar(64) NOT NULL UNIQUE,
    embedding_space varchar(160) NOT NULL,
    chunk_count integer NOT NULL CHECK (chunk_count > 0),
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE UNIQUE INDEX IF NOT EXISTS knowledge_documents_name_idx
    ON knowledge_documents (lower(document_name));

CREATE TABLE IF NOT EXISTS knowledge_chunks (
    id uuid PRIMARY KEY,
    content text NOT NULL,
    metadata jsonb NOT NULL,
    embedding vector(768) NOT NULL,
    document_id uuid GENERATED ALWAYS AS ((metadata->>'documentId')::uuid) STORED NOT NULL
        REFERENCES knowledge_documents (id) ON DELETE CASCADE
);
CREATE INDEX IF NOT EXISTS knowledge_chunks_document_idx ON knowledge_chunks (document_id);
CREATE INDEX IF NOT EXISTS knowledge_chunks_embedding_idx
    ON knowledge_chunks USING hnsw (embedding vector_cosine_ops);

COMMIT;
