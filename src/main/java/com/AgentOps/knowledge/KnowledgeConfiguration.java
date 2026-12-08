package com.AgentOps.knowledge;

import com.google.genai.Client;
import com.google.genai.types.HttpOptions;
import com.google.genai.types.HttpRetryOptions;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.google.genai.embedding.GoogleGenAiEmbeddingConnectionDetails;
import org.springframework.ai.google.genai.text.GoogleGenAiTextEmbeddingModel;
import org.springframework.ai.google.genai.text.GoogleGenAiTextEmbeddingOptions;
import org.springframework.ai.vectorstore.pgvector.PgVectorStore;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(KnowledgeProperties.class)
public class KnowledgeConfiguration {
    @Bean(destroyMethod = "close")
    @ConditionalOnProperty(prefix = "agent.knowledge", name = "enabled", havingValue = "true")
    Client knowledgeGeminiClient(KnowledgeProperties properties) {
        if (properties.embeddingApiKey() == null || properties.embeddingApiKey().isBlank()) {
            throw new IllegalStateException("Set KNOWLEDGE_EMBEDDING_API_KEY before enabling the knowledge base.");
        }
        return Client.builder().apiKey(properties.embeddingApiKey()).vertexAI(false)
                .httpOptions(HttpOptions.builder().timeout(properties.embeddingTimeoutSeconds() * 1000)
                        .retryOptions(HttpRetryOptions.builder().attempts(1).build()).build())
                .build();
    }

    @Bean
    @ConditionalOnProperty(prefix = "agent.knowledge", name = "enabled", havingValue = "true")
    EmbeddingModel knowledgeEmbeddingModel(@Qualifier("knowledgeGeminiClient") Client client, KnowledgeProperties properties) {
        var connection = GoogleGenAiEmbeddingConnectionDetails.builder().genAiClient(client).build();
        var options = GoogleGenAiTextEmbeddingOptions.builder()
                .model(properties.embeddingModel()).dimensions(KnowledgeProperties.DIMENSIONS).build();
        return new GoogleGenAiTextEmbeddingModel(connection, options, new RetryTemplate(RetryPolicy.withMaxRetries(0)));
    }

    @Bean
    @ConditionalOnProperty(prefix = "agent.knowledge", name = "enabled", havingValue = "true")
    PgVectorStore knowledgeVectorStore(JdbcTemplate jdbc, @Qualifier("knowledgeEmbeddingModel") EmbeddingModel model) {
        return PgVectorStore.builder(jdbc, model).vectorTableName("knowledge_chunks")
                .dimensions(KnowledgeProperties.DIMENSIONS).initializeSchema(false).build();
    }
}
