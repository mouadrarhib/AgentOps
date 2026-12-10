package com.AgentOps.agent;

import com.AgentOps.exceptions.AiProviderException;
import com.openai.client.OpenAIClient;
import com.openai.client.okhttp.OpenAIOkHttpClient;
import com.openai.errors.OpenAIServiceException;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.annotation.PreDestroy;
import okhttp3.OkHttpClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.metadata.EmptyUsage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.URI;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
@EnableConfigurationProperties(DeepSeekProperties.class)
public class AgentChatModelAdapter {
    private static final int MAX_RESPONSE_BYTES = 1_000_000;
    private final DeepSeekProperties properties;
    private final OpenAIClient client;
    private final ChatModel model;
    private final MeterRegistry meters;

    public AgentChatModelAdapter(DeepSeekProperties properties, ObjectMapper mapper, MeterRegistry meters) {
        this.properties = properties;
        this.meters = meters;
        URI base = properties.baseUrl();
        if (!("https".equals(base.getScheme()) || "http".equals(base.getScheme())) || base.getHost() == null
                || base.getUserInfo() != null || base.getQuery() != null || base.getFragment() != null) {
            throw new IllegalStateException("DEEPSEEK_BASE_URL must be an HTTP(S) API base URL.");
        }
        if (!configured()) {
            client = null;
            model = null;
            return;
        }
        Duration timeout = Duration.ofSeconds(properties.timeoutSeconds());
        var transport = new OkHttpClient.Builder()
                .connectTimeout(Duration.ofSeconds(10))
                .callTimeout(timeout)
                .readTimeout(timeout)
                .writeTimeout(timeout)
                .followRedirects(false)
                .retryOnConnectionFailure(false)
                .addInterceptor(chain -> {
                    var response = chain.proceed(chain.request());
                    try {
                        if (!response.isSuccessful()) { throw providerStatus(response.code()); }
                        try (var preview = response.peekBody(MAX_RESPONSE_BYTES + 1L)) {
                            byte[] bytes = preview.bytes();
                            if (bytes.length > MAX_RESPONSE_BYTES) { throw invalidResponse(); }
                            requireFunctionTools(mapper.readTree(bytes));
                        }
                        return response;
                    } catch (RuntimeException | IOException exception) {
                        response.close();
                        throw exception;
                    }
                })
                .build();
        client = OpenAIOkHttpClient.builder()
                .apiKey(properties.apiKey())
                .baseUrl(stripTrailingSlashes(base.toString()))
                .okHttpClient(transport)
                .maxRetries(0)
                .build();
        model = OpenAiChatModel.builder().openAiClient(client).openAiClientAsync(client.async()).build();
    }

    @PreDestroy
    void close() {
        if (client != null) { client.close(); }
    }
    /**
     * Drops any trailing slashes from an API base so the path can be appended.
     * Written as a reverse scan rather than {@code replaceAll("/+$", "")}: the
     * regex form is flagged as super-linear backtracking by static analysis, and
     * this is both linear and allocation-free.
     */
    static String stripTrailingSlashes(String value) {
        int end = value.length();
        while (end > 0 && value.charAt(end - 1) == '/') {
            end--;
        }
        return value.substring(0, end);
    }

    public void requireConfigured() {
        if (!configured()) {
            throw new AiProviderException(HttpStatus.SERVICE_UNAVAILABLE, "The AI provider is not configured.");
        }
    }

    private boolean configured() {
        return properties.apiKey() != null && !properties.apiKey().isBlank();
    }

    public AssistantMessage complete(List<Message> messages, List<Map<String, Object>> tools) {
        return complete(messages, tools, properties.maxOutputTokens(), tools.isEmpty() ? "reply" : "tool_selection");
    }

    public String completeWithoutTools(List<Message> messages, int maxOutputTokens) {
        AssistantMessage output = complete(messages, List.of(),
                Math.min(maxOutputTokens, properties.maxOutputTokens()), "rag_generation");
        return output.getText();
    }

    public String completeRouting(List<Message> messages) {
        return complete(messages, List.of(), Math.min(256, properties.maxOutputTokens()), "policy_routing").getText();
    }

    private AssistantMessage complete(List<Message> messages, List<Map<String, Object>> tools, int maxOutputTokens,
                                      String purpose) {
        requireConfigured();
        // Send schemas only. The model receives no tool callbacks or executable application services.
        Map<String, Object> extra = new LinkedHashMap<>();
        if (!tools.isEmpty()) { extra.put("tools", tools); }
        String host = properties.baseUrl().getHost();
        if ("openrouter.ai".equalsIgnoreCase(host)) { extra.put("reasoning", Map.of("enabled", false)); }
        if ("api.deepseek.com".equalsIgnoreCase(host)) { extra.put("thinking", Map.of("type", "disabled")); }
        // Spring AI 2.1 uses the prompt options as-is, without merging model defaults.
        var options = OpenAiChatOptions.builder()
                .model(properties.model())
                .maxTokens(maxOutputTokens)
                .replayReasoningContent(false)
                .extraBody(extra)
                .toolChoice(tools.isEmpty() ? "none" : null)
                .build();
        // This manually built model uses Spring AI's default NOOP ObservationRegistry.
        Timer.Sample sample = Timer.start(meters);
        String outcome = "failure";
        try {
            var output = request(new Prompt(messages, options), purpose);
            if (("rag_generation".equals(purpose) || "policy_routing".equals(purpose)) && output.hasToolCalls()) {
                throw invalidResponse();
            }
            outcome = "success";
            return output;
        } catch (AiProviderException exception) {
            if (exception instanceof ProviderHttpException provider && provider.status == 429) {
                outcome = "rate_limited";
            } else if (exception.getStatus() == HttpStatus.GATEWAY_TIMEOUT
                    || exception instanceof ProviderHttpException provider && (provider.status == 408 || provider.status == 504)) {
                outcome = "timeout";
            }
            throw exception;
        } finally {
            sample.stop(meters.timer("agentops.ai.request", "purpose", purpose, "outcome", outcome));
        }
    }

    private AssistantMessage request(Prompt prompt, String purpose) {
        try {
            var response = model.call(prompt);
            var usage = response.getMetadata().getUsage();
            if (usage != null && !(usage instanceof EmptyUsage)) {
                recordTokens(purpose, "input", usage.getPromptTokens());
                recordTokens(purpose, "output", usage.getCompletionTokens());
                recordTokens(purpose, "total", usage.getTotalTokens());
            }
            var choice = response.getResult();
            if (choice == null) { throw invalidResponse(); }
            AssistantMessage output = choice.getOutput();
            String finish = choice.getMetadata().getFinishReason();
            if (!"assistant".equals(output.getMetadata().get("role"))) { throw invalidResponse(); }
            String content = output.getText();
            if (content.length() > 20000) { throw invalidResponse(); }
            List<AssistantMessage.ToolCall> calls = output.getToolCalls();
            if (!calls.isEmpty()) {
                if (!"TOOL_CALLS".equals(finish) || calls.size() > properties.maxToolCalls()
                        || calls.stream().anyMatch(call -> !validCall(call))
                        || calls.stream().map(AssistantMessage.ToolCall::id).distinct().count() != calls.size()) {
                    throw invalidResponse();
                }
            } else if (!"STOP".equals(finish) || content.isBlank()) {
                throw invalidResponse();
            }
            // Rebuild with only public text and function data; never replay provider reasoning or metadata.
            return AssistantMessage.builder().content(content).toolCalls(calls).build();
        } catch (AiProviderException exception) {
            throw exception;
        } catch (OpenAIServiceException exception) {
            throw providerStatus(exception.statusCode());
        } catch (RuntimeException exception) {
            if (Thread.currentThread().isInterrupted()) {
                throw new AiProviderException(HttpStatus.SERVICE_UNAVAILABLE, "The AI request was interrupted.");
            }
            for (Throwable cause = exception.getCause(); cause != null; cause = cause.getCause()) {
                if (cause instanceof InterruptedException) {
                    Thread.currentThread().interrupt();
                    throw new AiProviderException(HttpStatus.SERVICE_UNAVAILABLE, "The AI request was interrupted.");
                }
                if (cause instanceof InterruptedIOException) {
                    throw new AiProviderException(HttpStatus.GATEWAY_TIMEOUT, "The AI provider timed out.");
                }
                if (cause instanceof IOException) {
                    throw new AiProviderException(HttpStatus.BAD_GATEWAY, "The AI provider could not be reached.");
                }
            }
            throw invalidResponse();
        }
    }

    private void recordTokens(String purpose, String type, Integer count) {
        if (count != null && count >= 0) {
            meters.counter("agentops.ai.tokens", "purpose", purpose, "type", type).increment(count);
        }
    }

    private static void requireFunctionTools(JsonNode body) {
        // The SDK drops non-function calls when building an AssistantMessage.
        JsonNode calls = body.path("choices").path(0).path("message").path("tool_calls");
        if (calls.isMissingNode() || calls.isNull()) { return; }
        if (!calls.isArray()) { throw invalidResponse(); }
        for (JsonNode call : calls) {
            if (!"function".equals(call.path("type").asString())) { throw invalidResponse(); }
        }
    }

    private static boolean validCall(AssistantMessage.ToolCall call) {
        return !call.id().isBlank() && call.id().length() <= 128
                && call.name().matches("[A-Za-z0-9_-]{1,128}") && call.arguments().length() <= 4000;
    }

    private static AiProviderException providerStatus(int status) {
        return new ProviderHttpException(status);
    }

    private static AiProviderException invalidResponse() {
        return new AiProviderException(HttpStatus.BAD_GATEWAY, "The AI provider returned an invalid response.");
    }

    private static class ProviderHttpException extends AiProviderException {
        private final int status;

        private ProviderHttpException(int status) {
            super(status == 429 ? HttpStatus.SERVICE_UNAVAILABLE : HttpStatus.BAD_GATEWAY,
                    status == 429 ? "The AI provider is busy. Try again later." : "The AI provider returned an invalid response.");
            this.status = status;
        }
    }
}
