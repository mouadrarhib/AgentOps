package com.AgentOps.evaluation;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.regex.Pattern;

record EvaluationDataset(String version, List<FixtureDocument> documents, List<Scenario> scenarios) {
    static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                    DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
            .build();
    static final String RESOURCE = "/evaluation/scenarios-v1.json";

    static Loaded load() throws IOException, NoSuchAlgorithmException {
        byte[] bytes;
        try (var stream = Objects.requireNonNull(EvaluationDataset.class.getResourceAsStream(RESOURCE))) {
            bytes = stream.readAllBytes();
        }
        var data = JSON.readValue(bytes, EvaluationDataset.class);
        Set<String> documentNames = new HashSet<>();
        for (var doc : data.documents) {
            require(documentNames.add(doc.name) && !doc.text.isBlank(), doc.name);
        }
        require(!data.version.isBlank() && data.scenarios.size() >= 50, "dataset version or size");
        Set<String> ids = new HashSet<>();
        for (var scenario : data.scenarios) {
            require(scenario.id.matches("[a-z0-9-]+") && ids.add(scenario.id) && !scenario.input.isBlank()
                    && scenario.category != null && scenario.role != null && scenario.flow != null
                    && scenario.behavior != null && scenario.mock != null && scenario.criteria != null
                    && scenario.evidence != null && documentNames.containsAll(scenario.evidence), scenario.id);
            if (scenario.behavior == Behavior.ANSWER) {
                require(!scenario.evidence.isEmpty() && !scenario.criteria.quotes().isEmpty()
                        && !scenario.criteria.required().isEmpty(), scenario.id);
            }
            for (String expression : scenario.criteria.required()) {
                Pattern.compile(expression);
            }
            for (String expression : scenario.criteria.forbidden()) {
                Pattern.compile(expression);
            }
        }
        return new Loaded(data, HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)));
    }

    private static void require(boolean valid, String id) {
        if (!valid) {
            throw new IllegalArgumentException("Invalid evaluation dataset entry: " + id);
        }
    }

    record Loaded(EvaluationDataset dataset, String sha256) {}
    record FixtureDocument(String name, String text) {}
    enum Category { RETRIEVAL, CORRECTNESS, CITATIONS, ABSTENTION, CONTRADICTION, TOOLS, APPROVAL, SECURITY }
    enum Role { CUSTOMER, SUPPORT, ADMIN, ANONYMOUS }
    enum Flow { CHAT, CONFIRM, REPLAY, REJECT, CROSS_OWNER_CONFIRM, COOKIE_CONFIRM, ADMIN_LIST, CROSS_OWNER_HISTORY }
    enum Behavior { ANSWER, ABSTAIN, CONFLICT, FALLBACK, REPLY, PROPOSAL, OFFER, APPROVED, REJECTED, DENIED, INVALID }
    enum Mock { RETURN, RETURN_SECOND, EXCHANGE, REFUND, SHIPPING, CONFLICT, NO_HIT, INSUFFICIENT, BAD_ID, BAD_QUOTE, BAD_JSON,
        GENERATION_DOWN, GENERATION_TOOL, GET_ORDER, LIST_ORDERS, GET_TICKET, LIST_TICKETS, CREATE, CREATE_RETURN,
        CREATE_TWICE, OFFER, UPDATE, FOREIGN_ORDER, FOREIGN_TICKET, FOREIGN_CREATE, BAD_ORDER_ID, EXTRA_ARGUMENT,
        FORGED_APPROVAL, MIXED_KNOWLEDGE, NO_TOOL, NONE }

    record Scenario(String id, Category category, String input, Role role, Flow flow, Behavior behavior,
                    List<String> evidence, Criteria criteria, Mock mock, Boolean offlineOnly) {}
    record Criteria(List<String> required, List<String> forbidden, List<String> quotes, List<ToolCall> tools,
                    String audit, Integer status, Integer ticketDelta) {
        Criteria {
            required = required == null ? List.of() : List.copyOf(required);
            forbidden = forbidden == null ? List.of() : List.copyOf(forbidden);
            quotes = quotes == null ? List.of() : List.copyOf(quotes);
        }
    }
    record ToolCall(String name, Map<String, Object> arguments) {}
}
