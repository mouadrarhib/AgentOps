package com.AgentOps.dto.response;

import java.util.UUID;

public record KnowledgeCitation(UUID documentId, String documentName, String source, String category,
                                int version, Integer page, int chunk, String excerpt) {
}
