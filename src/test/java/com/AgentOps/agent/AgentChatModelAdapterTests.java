package com.AgentOps.agent;

import com.AgentOps.exceptions.AiProviderException;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetSocketAddress;
import java.net.URI;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AgentChatModelAdapterTests {

    @Test
    void stripsOnlyTrailingSlashesFromTheApiBase() {
        assertEquals("https://api.deepseek.com", AgentChatModelAdapter.stripTrailingSlashes("https://api.deepseek.com///"));
        assertEquals("https://openrouter.ai/api/v1", AgentChatModelAdapter.stripTrailingSlashes("https://openrouter.ai/api/v1/"));
        assertEquals("https://openrouter.ai/api/v1", AgentChatModelAdapter.stripTrailingSlashes("https://openrouter.ai/api/v1"));
        assertEquals("", AgentChatModelAdapter.stripTrailingSlashes("///"));
        assertEquals("", AgentChatModelAdapter.stripTrailingSlashes(""));
    }

    @Test
    void incompleteProviderResponseTimesOutWithoutRetry() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var release = new CountDownLatch(1);
        var requests = new AtomicInteger();
        server.createContext("/chat/completions", exchange -> {
            requests.incrementAndGet();
            try (exchange) {
                exchange.sendResponseHeaders(200, 16);
                exchange.getResponseBody().write('{');
                exchange.getResponseBody().flush();
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
        var properties = new DeepSeekProperties("test-key", URI.create("http://127.0.0.1:" + server.getAddress().getPort()),
                "test-model", 2, 1, 1, 2, 256);
        var meters = new SimpleMeterRegistry();
        var client = new AgentChatModelAdapter(properties, JsonMapper.builder().build(), meters);
        try {
            var failure = assertThrows(AiProviderException.class,
                    () -> client.complete(List.of(new UserMessage("Test prompt")), List.of()));
            assertEquals(HttpStatus.GATEWAY_TIMEOUT, failure.getStatus());
            assertEquals("The AI provider timed out.", failure.getMessage());
            assertEquals(1, requests.get());
            assertEquals(1, meters.get("agentops.ai.request").tags("purpose", "reply", "outcome", "timeout").timer().count());
        } finally {
            release.countDown();
            server.stop(0);
            client.close();
        }
    }
}
