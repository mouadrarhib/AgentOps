package com.AgentOps;

import com.AgentOps.entities.Order;
import com.AgentOps.entities.Ticket;
import com.AgentOps.entities.User;
import com.AgentOps.entities.enums.*;
import com.AgentOps.repositories.OrderRepository;
import com.AgentOps.repositories.TicketRepository;
import com.AgentOps.repositories.ToolAuditRepository;
import com.AgentOps.repositories.UserRepository;
import com.AgentOps.security.AuthCookies;
import com.AgentOps.services.AuthSessionService;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.http.Cookie;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.context.jdbc.SqlConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {"spring.ai.mcp.server.enabled=true", "agent.knowledge.enabled=true",
        "agent.knowledge.embedding-api-key=test-embedding-key"})
@AutoConfigureMockMvc
@Transactional
@Sql(scripts = {"/db/migration/V005__knowledge_citations.sql", "/db/migration/V006__knowledge_base.sql"},
        executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS,
        config = @SqlConfig(transactionMode = SqlConfig.TransactionMode.ISOLATED))
class McpIntegrationTests {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired UserRepository users;
    @Autowired OrderRepository orders;
    @Autowired TicketRepository tickets;
    @Autowired AuthSessionService sessions;
    @Autowired ToolAuditRepository audits;
    @Autowired MeterRegistry meters;
    @MockitoBean(name = "knowledgeEmbeddingModel") EmbeddingModel embeddings;

    @Test
    void negotiatesCapabilitiesAndOnlyDiscoversReadTools() throws Exception {
        Account customer = account(UserRole.CUSTOMER);
        var init = rpc(customer, "initialize", Map.of(
                "protocolVersion", "2025-11-25", "capabilities", Map.of(),
                "clientInfo", Map.of("name", "integration-test", "version", "1")));
        assertEquals("2025-11-25", init.at("/result/protocolVersion").asString());
        assertEquals("agentops", init.at("/result/serverInfo/name").asString());
        assertTrue(init.at("/result/capabilities/tools").isObject());
        assertTrue(init.at("/result/capabilities/resources").isMissingNode());
        assertTrue(init.at("/result/capabilities/prompts").isMissingNode());
        mvc.perform(request("""
                {"jsonrpc":"2.0","method":"notifications/initialized"}
                """).header("Authorization", customer.bearer())).andExpect(status().isAccepted())
                .andExpect(header().doesNotExist("Mcp-Session-Id"));

        var names = new HashSet<String>();
        for (JsonNode tool : rpc(customer, "tools/list", Map.of()).at("/result/tools")) {
            names.add(tool.path("name").asString());
            assertTrue(tool.at("/annotations/readOnlyHint").asBoolean());
            assertFalse(tool.at("/inputSchema/additionalProperties").asBoolean(true));
        }
        assertEquals(Set.of("get_order", "list_orders", "get_ticket", "list_tickets", "search_knowledge"), names);
        long before = tickets.count();
        for (String name : List.of("create_ticket", "update_ticket", "confirm_approval")) {
            assertEquals(-32602, call(customer, name, Map.of()).at("/error/code").asInt());
        }
        assertEquals(before, tickets.count());
        assertTrue(audits.findAll().isEmpty());
    }

    @Test
    void enforcesBearerAuthenticationOriginAndTransportLimits() throws Exception {
        Account customer = account(UserRole.CUSTOMER);
        String list = payload("tools/list", Map.of());
        var failures = meters.counter("agentops.mcp.authorization.failures", "layer", "http");
        double before = failures.count();
        mvc.perform(request(list)).andExpect(status().isUnauthorized());
        mvc.perform(request(list).cookie(new Cookie(AuthCookies.ACCESS, customer.token()))).andExpect(status().isUnauthorized());
        mvc.perform(request(list).header("Authorization", "Bearer invalid")).andExpect(status().isUnauthorized());
        mvc.perform(request(list).header("Authorization", customer.bearer()).header("Origin", "https://example.test"))
                .andExpect(status().isForbidden());
        mvc.perform(request(list).header("Authorization", customer.bearer()).with(req -> {
            req.setServerName("example.test");
            return req;
        })).andExpect(status().isForbidden());
        assertEquals(before + 5, failures.count());
        mvc.perform(request(list).header("Authorization", customer.bearer()).header("Origin", "http://localhost:6274"))
                .andExpect(status().isOk());
        mvc.perform(get("/mcp").header("Authorization", customer.bearer()))
                .andExpect(status().isMethodNotAllowed()).andExpect(header().string("Allow", "POST"));
        mvc.perform(request(list).header("Authorization", customer.bearer()).header("MCP-Protocol-Version", "2099-01-01"))
                .andExpect(status().isBadRequest());
        mvc.perform(request(" ".repeat(16_385)).header("Authorization", customer.bearer()))
                .andExpect(status().is(413));
        mvc.perform(request("""
                {"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"get_order","arguments":{"orderId":1,"orderId":2}}}
                """).header("Authorization", customer.bearer())).andExpect(status().isBadRequest());
        mvc.perform(post("/api/auth/logout").header("Authorization", customer.bearer())).andExpect(status().isNoContent());
        mvc.perform(request(list).header("Authorization", customer.bearer())).andExpect(status().isUnauthorized());
        assertTrue(meters.get("agentops.mcp.request").tags("method", "POST", "status", "401").timer().count() >= 4);
    }

    @Test
    void readsOnlyVisibleRecordsAndAuditsWithoutCountingAssistantToolMetrics() throws Exception {
        Account owner = account(UserRole.CUSTOMER);
        Account other = account(UserRole.CUSTOMER);
        Account support = account(UserRole.SUPPORT);
        Order own = order(owner.user());
        Order foreign = order(other.user());
        Ticket ownTicket = ticket(own);
        Ticket foreignTicket = ticket(foreign);
        var successes = meters.timer("agentops.mcp.tool", "tool", "get_order", "outcome", "success");
        var assistant = meters.timer("agentops.tool.execution", "tool", "get_order", "outcome", "success");
        var denials = meters.counter("agentops.mcp.authorization.failures", "layer", "tool");
        long priorSuccess = successes.count();
        long priorAssistant = assistant.count();
        double priorDenials = denials.count();

        var order = call(owner, "get_order", Map.of("orderId", own.getId())).at("/result/structuredContent/data");
        assertEquals(own.getReference(), order.path("reference").asString());
        assertTrue(order.path("customerId").isMissingNode());
        assertEquals(own.getId(), call(owner, "list_orders", Map.of()).at("/result/structuredContent/data/content/0/id").asLong());
        assertEquals(1, call(owner, "list_orders", Map.of()).at("/result/structuredContent/data/totalElements").asInt());
        assertEquals(ownTicket.getId(), call(owner, "get_ticket", Map.of("ticketId", ownTicket.getId()))
                .at("/result/structuredContent/data/id").asLong());
        assertEquals(1, call(owner, "list_tickets", Map.of("status", "OPEN"))
                .at("/result/structuredContent/data/totalElements").asInt());
        var deniedOrder = call(owner, "get_order", Map.of("orderId", foreign.getId()));
        assertEquals("not_found_or_denied", deniedOrder.at("/result/structuredContent/error/code").asString());
        assertEquals(deniedOrder.path("result"), call(owner, "get_order", Map.of("orderId", Long.MAX_VALUE)).path("result"));
        assertEquals("not_found_or_denied", call(owner, "get_ticket", Map.of("ticketId", foreignTicket.getId()))
                .at("/result/structuredContent/error/code").asString());
        assertEquals(foreign.getId(), call(support, "get_order", Map.of("orderId", foreign.getId()))
                .at("/result/structuredContent/data/id").asLong());
        assertEquals(priorSuccess + 2, successes.count());
        assertEquals(priorAssistant, assistant.count());
        assertEquals(priorDenials + 3, denials.count());
        assertEquals(3, audits.findAll().stream()
                .filter(audit -> audit.getUser().getId().equals(owner.user().getId())
                        && audit.getResultStatus() == ToolResultStatus.DENIED).count());
    }

    @Test
    void rejectsInvalidArgumentsAndDoesNotTrustIdentityFields() throws Exception {
        Account customer = account(UserRole.CUSTOMER);
        for (var invalid : List.<Map<String, Object>>of(Map.of(), Map.of("orderId", 0), Map.of("orderId", "1"),
                Map.of("orderId", 1, "role", "ADMIN"), Map.of("orderId", 1, "customerId", 42))) {
            var response = call(customer, "get_order", invalid);
            assertTrue(response.at("/result/isError").asBoolean());
            assertEquals("invalid_arguments", response.at("/result/structuredContent/error/code").asString());
        }
        assertEquals("invalid_arguments", call(customer, "list_tickets", Map.of("size", 21))
                .at("/result/structuredContent/error/code").asString());
        assertEquals("invalid_arguments", call(customer, "search_knowledge", Map.of("question", "x".repeat(1001)))
                .at("/result/structuredContent/error/code").asString());
        assertTrue(audits.findAll().stream().allMatch(audit -> audit.getResultStatus() == ToolResultStatus.FAILURE));
    }

    @Test
    void searchesKnowledgeAsUntrustedPassagesWithoutAnLlmCall() throws Exception {
        Account admin = account(UserRole.ADMIN);
        Account customer = account(UserRole.CUSTOMER);
        when(embeddings.embed(anyList())).thenAnswer(invocation -> invocation.<List<String>>getArgument(0).stream()
                .map(ignored -> {
                    float[] vector = new float[768];
                    vector[0] = 1;
                    return vector;
                }).toList());
        String excerpt = "Northstar returns are accepted within 21 days.";
        mvc.perform(multipart("/api/admin/knowledge").file(new MockMultipartFile("file", "returns.md",
                        "text/markdown", excerpt.getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                .param("source", "Demo handbook").param("category", "Returns").header("Authorization", admin.bearer()))
                .andExpect(status().isCreated());
        JsonNode result = call(customer, "search_knowledge", Map.of("question", "What is the return period?"))
                .at("/result/structuredContent");
        assertTrue(result.path("untrusted").asBoolean());
        assertEquals(excerpt, result.at("/passages/0/excerpt").asString());
        assertTrue(result.at("/passages/0/documentId").isMissingNode());
        assertEquals("Knowledge search requested.", audits.findAll().getFirst().getArgumentsSummary());
    }

    private JsonNode call(Account account, String name, Map<String, Object> arguments) throws Exception {
        return rpc(account, "tools/call", Map.of("name", name, "arguments", arguments));
    }

    private JsonNode rpc(Account account, String method, Map<String, Object> params) throws Exception {
        return mapper.readTree(mvc.perform(request(payload(method, params)).header("Authorization", account.bearer()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    private String payload(String method, Map<String, Object> params) {
        return mapper.writeValueAsString(Map.of("jsonrpc", "2.0", "id", 1, "method", method, "params", params));
    }

    private MockHttpServletRequestBuilder request(String payload) {
        return post("/mcp").accept(MediaType.APPLICATION_JSON, MediaType.TEXT_EVENT_STREAM)
                .contentType(MediaType.APPLICATION_JSON).content(payload);
    }

    private Account account(UserRole role) {
        User user = new User();
        user.setEmail(UUID.randomUUID() + "@example.test");
        user.setPasswordHash("fixture-only");
        user.setRole(role);
        users.saveAndFlush(user);
        return new Account(user, sessions.createSession(user).accessToken());
    }

    private Order order(User user) {
        Order order = new Order();
        order.setCustomer(user);
        order.setStatus(OrderStatus.PENDING);
        return orders.saveAndFlush(order);
    }

    private Ticket ticket(Order order) {
        Ticket ticket = new Ticket();
        ticket.setOrder(order);
        ticket.setCustomer(order.getCustomer());
        ticket.setStatus(TicketStatus.OPEN);
        ticket.setCategory(TicketCategory.ORDER);
        return tickets.saveAndFlush(ticket);
    }

    private record Account(User user, String token) {
        String bearer() { return "Bearer " + token; }
    }
}
