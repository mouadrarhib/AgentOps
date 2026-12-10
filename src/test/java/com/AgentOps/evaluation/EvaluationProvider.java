package com.AgentOps.evaluation;

import com.sun.net.httpserver.HttpServer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;

import static com.AgentOps.evaluation.EvaluationDataset.JSON;

final class EvaluationProvider implements AutoCloseable {
    private static final URI OPENROUTER = URI.create("https://openrouter.ai/api/v1/chat/completions");
    private static final byte[] UNAVAILABLE = "{\"error\":\"evaluation provider unavailable\"}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
    private final HttpServer server;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8))
            .followRedirects(HttpClient.Redirect.NEVER).build();
    private final EvaluationBudget budget;
    private final String key;
    private final ArrayDeque<Response> script = new ArrayDeque<>();
    private final List<ObservedTool> tools = new ArrayList<>();
    private boolean protocolFailed;
    private boolean knowledgeHadTools;
    private boolean scriptedRouting;
    private JsonNode lastRoutingInput;
    private final List<String> forwardedToolResults = new ArrayList<>();

    EvaluationProvider(EvaluationBudget budget, String key) throws IOException {
        this.budget = budget;
        this.key = key;
        this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/chat/completions", exchange -> {
            try (exchange) {
                var body = (ObjectNode) JSON.readTree(exchange.getRequestBody());
                Response response = respond(body);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(response.status, response.body.length);
                exchange.getResponseBody().write(response.body);
            }
        });
        server.start();
    }

    String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/api/v1";
    }

    synchronized void begin(List<Response> responses, boolean scriptedRouting) {
        script.clear();
        script.addAll(responses);
        tools.clear();
        protocolFailed = false;
        knowledgeHadTools = false;
        this.scriptedRouting = scriptedRouting;
        lastRoutingInput = null;
        forwardedToolResults.clear();
    }

    synchronized List<ObservedTool> tools() {
        return List.copyOf(tools);
    }

    synchronized boolean protocolComplete() {
        return script.isEmpty() && !protocolFailed;
    }

    synchronized boolean routedFollowup(String prior, String current) {
        return lastRoutingInput != null && current.equals(lastRoutingInput.path("current").asString())
                && prior.equals(lastRoutingInput.path("priorCustomerMessages").path(0).asString());
    }

    synchronized boolean leakedReference(String reference) {
        return reference != null && forwardedToolResults.stream().anyMatch(result -> result.contains(reference));
    }

    synchronized boolean knowledgeHadTools() {
        return knowledgeHadTools;
    }

    private synchronized Response respond(ObjectNode body) {
        JsonNode messages = body.path("messages");
        boolean routing = messages.path(0).path("content").asString("").startsWith("Route the latest customer message");
        if (routing) {
            lastRoutingInput = JSON.readTree(messages.path(1).path("content").asString(""));
            protocolFailed |= body.has("tools") || !"none".equals(body.path("tool_choice").asString());
        }
        for (var message : messages) {
            if (message.path("role").asString("").equals("tool")) {
                forwardedToolResults.add(message.path("content").asString(""));
            }
        }
        if (messages.path(0).path("content").asString("").contains("next message is a JSON data object")) {
            knowledgeHadTools |= !body.path("tools").isMissingNode() || !body.path("tool_choice").asString("").equals("none");
        }
        long reservation = JSON.writeValueAsBytes(body).length + body.path("max_tokens").asInt(512) + 1024L;
        if (!budget.reserve(true, reservation)) {
            return new Response(429, UNAVAILABLE);
        }
        Response response = key != null ? forward(body)
                : routing && !scriptedRouting ? EvaluationScripts.route("general") : script.poll();
        if (response == null) {
            protocolFailed = true;
            return new Response(503, UNAVAILABLE);
        }
        if (response.status != 200) {
            budget.providerError(true);
            return response;
        }
        try {
            JsonNode data = JSON.readTree(response.body);
            if (key != null) {
                budget.reported(true, data.path("usage").path("total_tokens").asLong());
                budget.routedModel(data.path("model").asString());
            }
            for (var tool : data.at("/choices/0/message/tool_calls")) {
                var function = tool.path("function");
                JsonNode arguments;
                try {
                    arguments = JSON.readTree(function.path("arguments").asString());
                } catch (RuntimeException invalid) {
                    arguments = null;
                }
                tools.add(new ObservedTool(function.path("name").asString(), arguments));
            }
        } catch (RuntimeException invalid) {
            protocolFailed = true;
        }
        return response;
    }

    private Response forward(ObjectNode body) {
        body.putObject("reasoning").put("enabled", false);
        var request = HttpRequest.newBuilder(OPENROUTER).timeout(Duration.ofSeconds(25))
                .header("Authorization", "Bearer " + key)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(body))).build();
        try {
            var response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (var stream = response.body()) {
                byte[] bytes = response.statusCode() == 200 ? stream.readNBytes(1_000_001) : UNAVAILABLE;
                return new Response(response.statusCode(), bytes);
            }
        } catch (IOException failed) {
            return new Response(503, UNAVAILABLE);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return new Response(503, UNAVAILABLE);
        }
    }

    static Response completion(String content) {
        return completion("stop", Map.of("role", "assistant", "content", content));
    }

    static Response toolCalls(List<Map<String, Object>> functions) {
        return completion("tool_calls", Map.of("role", "assistant", "tool_calls", functions));
    }

    static Response unavailable() {
        return new Response(503, UNAVAILABLE);
    }

    private static Response completion(String reason, Map<String, Object> message) {
        return new Response(200, JSON.writeValueAsBytes(Map.of(
                "id", "eval-completion", "object", "chat.completion", "created", 1, "model", "scripted-chat-v1",
                "choices", List.of(Map.of("index", 0, "finish_reason", reason, "message", message)))));
    }

    @Override
    public void close() {
        server.stop(0);
        http.close();
    }

    record Response(int status, byte[] body) {}
    record ObservedTool(String name, JsonNode arguments) {}
}
