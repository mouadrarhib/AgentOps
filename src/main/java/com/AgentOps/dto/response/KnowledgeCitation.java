package com.AgentOps.dto.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.UUID;

public record KnowledgeCitation(UUID documentId, String documentName, String source, String category,
                                int version, Integer page, int chunk, String excerpt,
                                @JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> supportingQuotes) {
    public KnowledgeCitation {
        supportingQuotes = supportingQuotes == null ? List.of() : List.copyOf(supportingQuotes);
    }

    public KnowledgeCitation withSupportingQuotes(List<String> quotes) {
        return new KnowledgeCitation(documentId, documentName, source, category, version, page, chunk, excerpt, quotes);
    }
}
