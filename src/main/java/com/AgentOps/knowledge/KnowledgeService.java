package com.AgentOps.knowledge;

import com.AgentOps.dto.response.KnowledgeCitation;
import com.AgentOps.exceptions.AiProviderException;
import com.AgentOps.exceptions.BadRequestException;
import com.AgentOps.exceptions.ConflictException;
import com.AgentOps.exceptions.ResourceNotFoundException;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.ai.document.Document;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.vectorstore.EmbeddedDocument;
import org.springframework.ai.vectorstore.SearchRequest;
import org.springframework.ai.vectorstore.filter.FilterExpressionBuilder;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.*;

@Service
public class KnowledgeService {
    private static final String DOCUMENT_FIELDS = """
            id, document_name, source, category, version, chunk_count, updated_at
            """;
    private static final int EMBEDDING_BATCH_SIZE = 16;

    private final KnowledgeProperties properties;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final ObjectProvider<EmbeddingModel> embeddings;
    private final ObjectProvider<PgVectorStore> vectors;
    private final MeterRegistry meters;

    public KnowledgeService(KnowledgeProperties properties, JdbcTemplate jdbc, PlatformTransactionManager transactionManager,
            @Qualifier("knowledgeEmbeddingModel") ObjectProvider<EmbeddingModel> embeddings,
            @Qualifier("knowledgeVectorStore") ObjectProvider<PgVectorStore> vectors, MeterRegistry meters) {
        this.properties = properties;
        this.jdbc = jdbc;
        this.transactions = new TransactionTemplate(transactionManager);
        this.embeddings = embeddings;
        this.vectors = vectors;
        this.meters = meters;
    }

    public boolean enabled() {
        return properties.enabled();
    }

    public KnowledgePage list(int page, int size) {
        requireEnabled();
        List<KnowledgeDocument> results = jdbc.query("SELECT " + DOCUMENT_FIELDS + """
                FROM knowledge_documents ORDER BY updated_at DESC, id LIMIT ? OFFSET ?
                """, this::document, size + 1, (long) page * size);
        return new KnowledgePage(results.stream().limit(size).toList(), results.size() > size);
    }

    public KnowledgeDocument ingest(UUID existingId, Integer expectedVersion, MultipartFile file, String source, String category) {
        requireEnabled();
        String name = label(file.getOriginalFilename(), 200, "Document name");
        if (name.contains("/") || name.contains("\\")) {
            throw new BadRequestException("Use a filename without a path.");
        }
        source = label(source, 250, "Source");
        category = label(category, 80, "Category");
        if (file.isEmpty() || file.getSize() > 5 * 1024 * 1024) {
            throw new BadRequestException("Upload a nonempty document no larger than 5 MB.");
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException exception) {
            throw new BadRequestException("The uploaded file could not be read.");
        }
        String hash = hash(bytes);
        UUID id = existingId == null ? UUID.randomUUID() : existingId;
        int version = existingId == null ? 1 : expectedVersion + 1;
        if (existingId != null) {
            requireVersion(existingId, expectedVersion);
        }
        if (Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM knowledge_documents
                  WHERE (content_hash = ? OR lower(document_name) = lower(?)) AND id <> ?)
                """, Boolean.class, hash, name, id))) {
            throw duplicate();
        }

        var chunks = KnowledgeExtraction.extract(name, bytes);
        var upload = new KnowledgeDocument(id, name, source, category, version, chunks.size(), null);
        List<EmbeddedDocument> embedded = embed(chunks, upload);
        try {
            return transactions.execute(status -> persist(upload, expectedVersion, hash, embedded));
        } catch (DuplicateKeyException exception) {
            throw duplicate();
        }
    }

    public void delete(UUID id, int version) {
        requireEnabled();
        if (jdbc.update("DELETE FROM knowledge_documents WHERE id = ? AND version = ?", id, version) == 0) {
            throw staleOrMissing(id);
        }
    }

    public List<KnowledgeCitation> search(String question) {
        requireEnabled();
        // Avoid calling the provider if no compatible documents are indexed.
        if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM knowledge_documents WHERE embedding_space = ?)
                """, Boolean.class, properties.embeddingSpace()))) {
            recordRetrieval("no_index", 0);
            return List.of();
        }
        String boundedQuery = question.codePoints().limit(1000).collect(StringBuilder::new,
                StringBuilder::appendCodePoint, StringBuilder::append).toString();
        var filter = new FilterExpressionBuilder().eq("embeddingSpace", properties.embeddingSpace()).build();
        var request = SearchRequest.builder().query(boundedQuery).topK(properties.topK())
                .similarityThreshold(properties.similarityThreshold()).filterExpression(filter).build();
        float[] queryVector = embedBatch(List.of(boundedQuery), "query").getFirst();
        List<Document> documents = retrieve(queryVector, request);
        for (Document document : documents) {
            Double score = document.getScore();
            if (score != null && Double.isFinite(score) && score >= 0) {
                meters.summary("agentops.rag.similarity").record(score);
            }
        }
        if (documents.size() < properties.minMatches()) {
            recordRetrieval(documents.isEmpty() ? "empty" : "below_minimum", documents.size());
            return List.of();
        }
        var citations = documents.stream().map(this::citation).toList();
        recordRetrieval("matched", documents.size());
        return citations;
    }

    private List<Document> retrieve(float[] queryVector, SearchRequest request) {
        Timer.Sample sample = Timer.start(meters);
        String outcome = "failure";
        try {
            var documents = vectors.getObject().similaritySearch(queryVector, request);
            outcome = "success";
            return documents;
        } finally {
            sample.stop(meters.timer("agentops.rag.retrieval", "outcome", outcome));
        }
    }

    private void recordRetrieval(String outcome, int count) {
        meters.counter("agentops.rag.results", "outcome", outcome).increment();
        meters.summary("agentops.rag.passages").record(count);
    }

    private KnowledgeDocument persist(KnowledgeDocument upload, Integer expectedVersion, String hash, List<EmbeddedDocument> chunks) {
        if (expectedVersion == null) {
            jdbc.update("""
                    INSERT INTO knowledge_documents (id, document_name, source, category, version, content_hash, embedding_space, chunk_count)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    """, upload.id(), upload.documentName(), upload.source(), upload.category(),
                    upload.version(), hash, properties.embeddingSpace(), upload.chunkCount());
        } else {
            int updated = jdbc.update("""
                    UPDATE knowledge_documents SET document_name = ?, source = ?, category = ?, version = ?,
                        content_hash = ?, embedding_space = ?, chunk_count = ?, updated_at = CURRENT_TIMESTAMP
                    WHERE id = ? AND version = ?
                    """, upload.documentName(), upload.source(), upload.category(), upload.version(), hash,
                    properties.embeddingSpace(), upload.chunkCount(), upload.id(), expectedVersion);
            if (updated == 0) {
                throw staleOrMissing(upload.id());
            }
            jdbc.update("DELETE FROM knowledge_chunks WHERE document_id = ?", upload.id());
        }
        vectors.getObject().upsert(chunks);
        return jdbc.queryForObject("SELECT " + DOCUMENT_FIELDS + "FROM knowledge_documents WHERE id = ?", this::document, upload.id());
    }

    private List<EmbeddedDocument> embed(List<KnowledgeExtraction.Chunk> chunks, KnowledgeDocument upload) {
        List<EmbeddedDocument> embedded = new ArrayList<>(chunks.size());
        for (int start = 0; start < chunks.size(); start += EMBEDDING_BATCH_SIZE) {
            var batch = chunks.subList(start, Math.min(chunks.size(), start + EMBEDDING_BATCH_SIZE));
            var values = embedBatch(batch.stream().map(KnowledgeExtraction.Chunk::content).toList(), "ingest");
            for (int index = 0; index < batch.size(); index++) {
                var chunk = batch.get(index);
                var metadata = new HashMap<String, Object>(Map.of(
                        "documentId", upload.id().toString(), "documentName", upload.documentName(), "source", upload.source(),
                        "category", upload.category(), "version", upload.version(), "chunk", chunk.number(),
                        "embeddingSpace", properties.embeddingSpace()));
                if (chunk.page() != null) {
                    metadata.put("page", chunk.page());
                }
                var document = new Document(UUID.randomUUID().toString(), chunk.content(), metadata);
                embedded.add(new EmbeddedDocument(document, values.get(index)));
            }
        }
        return embedded;
    }

    private List<float[]> embedBatch(List<String> texts, String purpose) {
        Timer.Sample sample = Timer.start(meters);
        String outcome = "failure";
        try {
            List<float[]> generated;
            try {
                generated = embeddings.getObject().embed(texts);
            } catch (RuntimeException exception) {
                throw new AiProviderException(HttpStatus.BAD_GATEWAY, "The knowledge embedding provider is unavailable.");
            }
            if (generated == null || generated.size() != texts.size()
                    || generated.stream().anyMatch(vector -> !validVector(vector))) {
                throw new AiProviderException(HttpStatus.BAD_GATEWAY, "The knowledge embedding provider returned invalid vectors.");
            }
            outcome = "success";
            return generated;
        } finally {
            sample.stop(meters.timer("agentops.rag.embedding", "purpose", purpose, "outcome", outcome));
        }
    }

    private boolean validVector(float[] vector) {
        if (vector == null || vector.length != KnowledgeProperties.DIMENSIONS) {
            return false;
        }
        boolean nonzero = false;
        for (float value : vector) {
            if (!Float.isFinite(value)) {
                return false;
            }
            nonzero |= value != 0;
        }
        return nonzero;
    }

    private KnowledgeCitation citation(Document document) {
        var metadata = document.getMetadata();
        return new KnowledgeCitation(UUID.fromString((String) metadata.get("documentId")),
                (String) metadata.get("documentName"), (String) metadata.get("source"), (String) metadata.get("category"),
                ((Number) metadata.get("version")).intValue(), (Integer) metadata.get("page"),
                ((Number) metadata.get("chunk")).intValue(), document.getText(), List.of());
    }

    private KnowledgeDocument document(ResultSet row, int rowNum) throws SQLException {
        return new KnowledgeDocument(row.getObject("id", UUID.class), row.getString("document_name"), row.getString("source"),
                row.getString("category"), row.getInt("version"), row.getInt("chunk_count"),
                row.getObject("updated_at", OffsetDateTime.class));
    }

    private void requireEnabled() {
        if (!enabled()) {
            throw new AiProviderException(HttpStatus.SERVICE_UNAVAILABLE, "The knowledge base is not enabled.");
        }
    }

    private void requireVersion(UUID id, int version) {
        if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM knowledge_documents WHERE id = ? AND version = ?)
                """, Boolean.class, id, version))) {
            throw staleOrMissing(id);
        }
    }

    private RuntimeException staleOrMissing(UUID id) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM knowledge_documents WHERE id = ?)", Boolean.class, id))
                ? new ConflictException("This document changed. Refresh the list and try again.")
                : new ResourceNotFoundException("Knowledge document not found.");
    }

    private static String label(String text, int maxLength, String field) {
        if (text == null || text.isBlank() || text.length() > maxLength || text.matches("(?s).*[\\p{Cc}\\p{Cf}].*")) {
            throw new BadRequestException(field + " must be plain text, up to " + maxLength + " characters.");
        }
        return text.strip();
    }

    private static String hash(byte[] contents) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(contents));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable.", exception);
        }
    }

    private static ConflictException duplicate() {
        return new ConflictException("A document with the same name or file contents already exists. Use Replace to update it.");
    }

    public record KnowledgeDocument(UUID id, String documentName, String source, String category,
                                    int version, int chunkCount, OffsetDateTime updatedAt) {}

    public record KnowledgePage(List<KnowledgeDocument> documents, boolean hasNext) {}
}
