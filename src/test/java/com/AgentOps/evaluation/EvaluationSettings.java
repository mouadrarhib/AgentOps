package com.AgentOps.evaluation;

import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.Set;

record EvaluationSettings(String mode, String datasourceUrl, String chatModel, String embeddingModel,
                          int maxRequests, long maxTokens, Set<String> caseIds) {
    static EvaluationSettings load() {
        String database = System.getenv("DB_NAME");
        String host = System.getenv().getOrDefault("DB_HOST", "127.0.0.1");
        String port = System.getenv().getOrDefault("DB_PORT", "5432");
        if (database == null || !database.matches("agentops_(ci|eval_[a-z0-9_]+)")
                || !Set.of("127.0.0.1", "localhost").contains(host) || !port.matches("[0-9]{1,5}")
                || !"create-drop".equals(System.getenv("DB_DDL_AUTO"))) {
            throw new IllegalStateException("Evaluation requires explicit DB_DDL_AUTO=create-drop and a disposable loopback "
                    + "database named agentops_eval_* (or agentops_ci for CI).");
        }
        String url = "jdbc:postgresql://" + host + ":" + port + "/" + database;
        String mode = System.getProperty("agentops.eval.mode", "offline");
        if ("offline".equals(mode)) {
            return new EvaluationSettings(mode, url, "scripted-chat-v1", "deterministic-embedding-v1",
                    Integer.MAX_VALUE, Long.MAX_VALUE, Set.of());
        }
        if (!"live".equals(mode) || !"true".equals(System.getenv("AGENTOPS_EVAL_ALLOW_LIVE"))
                || !database.startsWith("agentops_eval_")) {
            throw new IllegalStateException("Live evaluation requires AGENTOPS_EVAL_ALLOW_LIVE=true and its own agentops_eval_* database.");
        }
        String model = System.getProperty("agentops.eval.chatModel", "openrouter/free");
        if (!model.equals("openrouter/free") && !model.matches("[a-zA-Z0-9._-]+/[a-zA-Z0-9._-]+:free")) {
            throw new IllegalArgumentException("Choose openrouter/free or an explicitly :free OpenRouter model.");
        }
        String embedding = System.getProperty("agentops.eval.embeddingModel", "gemini-embedding-001");
        int requests = Integer.parseInt(System.getProperty("agentops.eval.maxRequests", "12"));
        long tokens = Long.parseLong(System.getProperty("agentops.eval.maxTokens", "30000"));
        String selection = System.getProperty("agentops.eval.cases", "");
        if (selection.isBlank() || requests < 1 || requests > 100 || tokens < 1 || tokens > 1_000_000) {
            throw new IllegalArgumentException("Specify live case IDs and budgets: requests 1–100, tokens 1–1000000.");
        }
        requireKey("AGENTOPS_EVAL_OPENROUTER_KEY");
        requireKey("AGENTOPS_EVAL_GEMINI_KEY");
        return new EvaluationSettings(mode, url, model, embedding, requests, tokens,
                new LinkedHashSet<>(Arrays.asList(selection.strip().split("\\s*,\\s*", -1))));
    }

    boolean live() {
        return "live".equals(mode);
    }

    static String requireKey(String variable) {
        String key = System.getenv(variable);
        if (key == null || key.isBlank()) {
            throw new IllegalStateException("Set " + variable + " for a live run.");
        }
        return key;
    }
}
