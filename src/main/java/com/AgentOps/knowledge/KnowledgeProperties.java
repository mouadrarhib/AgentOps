package com.AgentOps.knowledge;

import jakarta.validation.constraints.*;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("agent.knowledge")
public record KnowledgeProperties(boolean enabled, String embeddingApiKey,
        @NotBlank @Pattern(regexp = "[A-Za-z0-9._-]{1,100}") String embeddingModel,
        @Min(2) @Max(60) int embeddingTimeoutSeconds, @Min(1) @Max(8) int topK,
        @Min(1) @Max(8) int minMatches, @DecimalMin("0.01") @DecimalMax(value = "1.0", inclusive = false) double similarityThreshold) {
    public static final int DIMENSIONS = 768;

    @AssertTrue(message = "Knowledge minimum matches must not exceed top K.")
    public boolean isRetrievalConfigurationValid() {
        return minMatches <= topK;
    }

    public String embeddingSpace() {
        return "gemini:" + embeddingModel + ":" + DIMENSIONS;
    }

    @Override
    public String toString() {
        return "KnowledgeProperties[enabled=" + enabled + ", model=" + embeddingModel + "]";
    }
}
