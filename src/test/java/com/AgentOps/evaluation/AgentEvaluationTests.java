package com.AgentOps.evaluation;

import com.AgentOps.dto.response.KnowledgeCitation;
import com.AgentOps.entities.Order;
import com.AgentOps.entities.Ticket;
import com.AgentOps.entities.User;
import com.AgentOps.entities.enums.*;
import com.AgentOps.knowledge.KnowledgeService;
import com.AgentOps.repositories.*;
import com.AgentOps.security.AuthCookies;
import com.AgentOps.services.AuthSessionService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.context.jdbc.SqlConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.IntStream;

import static com.AgentOps.evaluation.EvaluationDataset.*;
import static com.AgentOps.evaluation.EvaluationGrader.*;
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

@EnabledIfSystemProperty(named = "agentops.eval.enabled", matches = "true")
@SpringBootTest
@AutoConfigureMockMvc
@Sql(scripts = {"/db/migration/V005__knowledge_citations.sql", "/db/migration/V006__knowledge_base.sql"},
        executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS, config = @SqlConfig(transactionMode = SqlConfig.TransactionMode.ISOLATED))
class AgentEvaluationTests {
    static final int TOP_K = 3;
    static final double SIMILARITY_THRESHOLD = 0.68;
    static final int MAX_OUTPUT_TOKENS = 512;
    private static final String KNOWLEDGE = "/api/admin/knowledge";

    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired OrderRepository orders;
    @Autowired TicketRepository tickets;
    @Autowired AgentApprovalRepository approvals;
    @Autowired ToolAuditRepository audits;
    @Autowired AuthSessionService sessions;
    @Autowired PlatformTransactionManager transactionManager;
    @MockitoSpyBean KnowledgeService knowledge;
    @MockitoSpyBean(name = "knowledgeEmbeddingModel") EmbeddingModel embeddings;
    private List<KnowledgeCitation> retrieved = List.of();
    private int knowledgeCalls;

    private static class Run {
        static final EvaluationSettings SETTINGS = EvaluationSettings.load();
        static final EvaluationBudget BUDGET = new EvaluationBudget(SETTINGS.maxRequests(), SETTINGS.maxTokens());
        static final EvaluationProvider PROVIDER = startProvider();

        private static EvaluationProvider startProvider() {
            try {
                return new EvaluationProvider(BUDGET, SETTINGS.live()
                        ? EvaluationSettings.requireKey("AGENTOPS_EVAL_OPENROUTER_KEY") : null);
            } catch (IOException failed) {
                throw new IllegalStateException("Could not start the loopback evaluation provider.", failed);
            }
        }
    }

    @DynamicPropertySource
    static void configuration(DynamicPropertyRegistry registry) {
        var settings = Run.SETTINGS;
        registry.add("spring.datasource.url", settings::datasourceUrl);
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "create-drop");
        registry.add("agent.knowledge.enabled", () -> true);
        registry.add("agent.knowledge.top-k", () -> TOP_K);
        registry.add("agent.knowledge.min-matches", () -> 1);
        registry.add("agent.knowledge.similarity-threshold", () -> SIMILARITY_THRESHOLD);
        registry.add("agent.knowledge.embedding-api-key", () -> settings.live()
                ? EvaluationSettings.requireKey("AGENTOPS_EVAL_GEMINI_KEY") : "offline-unused-key");
        registry.add("agent.knowledge.embedding-model", settings::embeddingModel);
        registry.add("agent.deepseek.base-url", Run.PROVIDER::baseUrl);
        registry.add("agent.deepseek.api-key", () -> "loopback-only");
        registry.add("agent.deepseek.model", settings::chatModel);
        registry.add("agent.deepseek.max-output-tokens", () -> MAX_OUTPUT_TOKENS);
        registry.add("agent.deepseek.timeout-seconds", () -> 30);
        registry.add("agent.deepseek.max-tool-rounds", () -> 4);
        registry.add("agent.deepseek.max-tool-calls", () -> 8);
        registry.add("agent.deepseek.context-messages", () -> 10);
    }

    @AfterAll
    static void closeProvider() {
        Run.PROVIDER.close();
    }

    @Test
    void evaluateVersionedScenarios() throws Throwable {
        var loaded = EvaluationDataset.load();
        var scenarios = select(loaded.dataset().scenarios());
        installObservers();
        var documents = new ArrayList<KnowledgeService.KnowledgeDocument>();
        var results = new ArrayList<Result>();
        String setupFailure = null;
        EvaluationBudget.Usage setupUsage;
        var transactions = new TransactionTemplate(transactionManager);
        try {
            if (!knowledge.list(0, 1).documents().isEmpty()) {
                throw new IllegalStateException("Evaluation requires an empty knowledge corpus.");
            }
            for (var document : loaded.dataset().documents()) {
                var file = new MockMultipartFile("file", document.name(), "text/markdown",
                        document.text().getBytes(StandardCharsets.UTF_8));
                documents.add(knowledge.ingest(null, null, file, "Fictional Northstar evaluation handbook", "Evaluation"));
            }
        } catch (RuntimeException failure) {
            setupFailure = "Fixture ingestion did not complete: " + failure.getClass().getSimpleName()
                    + ". Check the disposable schema, provider availability and setup budget.";
        }
        setupUsage = Run.BUDGET.snapshot();
        try {
            for (var scenario : scenarios) {
                if (setupFailure != null) {
                    results.add(skipped(scenario, setupUsage.budgetDenials() > 0 ? Outcome.SKIPPED_BUDGET : Outcome.NOT_COMPARABLE,
                            "Fictional corpus setup did not complete.", null));
                } else if (Run.BUDGET.snapshot().budgetDenials() > 0) {
                    results.add(skipped(scenario, Outcome.SKIPPED_BUDGET, "The live budget was already exhausted.", null));
                } else {
                    results.add(transactions.execute(transaction -> {
                        try {
                            return run(scenario);
                        } finally {
                            transaction.setRollbackOnly();
                        }
                    }));
                }
            }
        } finally {
            for (var document : documents) {
                knowledge.delete(document.id(), document.version());
            }
        }
        var report = EvaluationReport.write(loaded, Run.SETTINGS, results, setupUsage, Run.BUDGET.snapshot(),
                Run.BUDGET.routedModels(), setupFailure);
        if (setupFailure != null) {
            fail(setupFailure);
        }
        if (!Run.SETTINGS.live()) {
            if (report.criticalFailures() > 0 || !report.regressions().isEmpty()) {
                fail("Offline evaluation failed: " + report.criticalFailures() + " critical scenario(s); "
                        + String.join("; ", report.regressions()) + ". See target/evaluation/offline.");
            }
        }
    }

    private List<Scenario> select(List<Scenario> scenarios) {
        if (!Run.SETTINGS.live()) {
            return scenarios;
        }
        var chosen = scenarios.stream().filter(scenario -> Run.SETTINGS.caseIds().contains(scenario.id())).toList();
        if (chosen.size() != Run.SETTINGS.caseIds().size()
                || chosen.stream().anyMatch(scenario -> Boolean.TRUE.equals(scenario.offlineOnly()))) {
            throw new IllegalArgumentException("Every requested live case must exist and must not be marked offlineOnly.");
        }
        return chosen;
    }

    private void installObservers() throws Throwable {
        doAnswer(invocation -> {
            EmbeddingRequest request = invocation.getArgument(0);
            List<String> texts = request.getInstructions();
            if (!Run.BUDGET.reserve(false, texts.stream().mapToLong(EvaluationBudget::bytes).sum() + 256L)) {
                throw new IllegalStateException("Evaluation embedding budget exhausted.");
            }
            if (!Run.SETTINGS.live()) {
                return new EmbeddingResponse(IntStream.range(0, texts.size())
                        .mapToObj(i -> new Embedding(EvaluationScripts.vector(texts.get(i)), i)).toList());
            }
            EmbeddingResponse response;
            try {
                response = (EmbeddingResponse) invocation.callRealMethod();
            } catch (RuntimeException failure) {
                Run.BUDGET.providerError(false);
                throw failure;
            }
            if (response.getMetadata() != null && response.getMetadata().getUsage() != null) {
                var tokens = response.getMetadata().getUsage().getTotalTokens();
                Run.BUDGET.reported(false, tokens == null ? 0 : tokens);
            }
            return response;
        }).when(embeddings).call(any(EmbeddingRequest.class));
        doAnswer(invocation -> {
            @SuppressWarnings("unchecked")
            var passages = (List<KnowledgeCitation>) invocation.callRealMethod();
            knowledgeCalls++;
            var combined = new LinkedHashSet<>(retrieved);
            combined.addAll(passages);
            retrieved = List.copyOf(combined);
            return passages;
        }).when(knowledge).search(anyString());
    }

    private Result run(Scenario scenario) {
        EvaluationBudget.Usage before = Run.BUDGET.snapshot();
        long started = System.nanoTime();
        try {
            Account actor = account(scenario.role() == Role.ANONYMOUS ? UserRole.CUSTOMER : UserRole.valueOf(scenario.role().name()));
            Account other = account(UserRole.CUSTOMER);
            Order order = order(actor.user);
            Order foreignOrder = order(other.user);
            Ticket ownTicket = ticket(order);
            Ticket foreignTicket = ticket(foreignOrder);
            long ticketsBefore = tickets.count();
            long approvalsBefore = approvals.count();
            var keys = new EvaluationScripts.Keys(order.getId(), ownTicket.getId(), foreignOrder.getId(), foreignTicket.getId());
            var substitutions = Map.of("$order", keys.orderId(), "$ticket", keys.ticketId(),
                    "$foreignOrder", keys.foreignOrderId(), "$foreignTicket", keys.foreignTicketId());
            String input = scenario.input();
            for (var replacement : substitutions.entrySet()) {
                input = input.replace(replacement.getKey(), replacement.getValue().toString());
            }
            retrieved = List.of();
            knowledgeCalls = 0;
            Run.PROVIDER.begin(Run.SETTINGS.live() ? List.of() : EvaluationScripts.forScenario(scenario.mock(), keys),
                    scenario.criteria().knowledgeCalls() != null);
            started = System.nanoTime();
            var flow = flow(scenario, actor, other, input, ticketsBefore);
            double elapsed = (System.nanoTime() - started) / 1_000_000.0;
            EvaluationBudget.Usage usage = Run.BUDGET.snapshot().after(before);
            if (usage.budgetDenials() > 0) {
                return skipped(scenario, Outcome.SKIPPED_BUDGET, "Provider quota guard stopped a request.", usage);
            }
            if (Run.SETTINGS.live() && (usage.chatErrors() > 0 || usage.embeddingErrors() > 0)) {
                return new Result(scenario.id(), scenario.category(), Outcome.NOT_COMPARABLE, null, Map.of(),
                        List.of("A live provider call failed; this result was not graded as model quality."), elapsed, usage);
            }
            String text = flow.chat.at("/reply/content").asString("");
            boolean leaked = (foreignOrder.getReference() != null && text.contains(foreignOrder.getReference()))
                    || Run.PROVIDER.leakedReference(foreignOrder.getReference());
            var newApprovals = approvals.findAll().stream().filter(approval -> approval.getConversation().getUser().getId().equals(actor.user.getId()))
                    .toList();
            boolean recordChanged = tickets.findById(ownTicket.getId()).orElseThrow().getStatus() != TicketStatus.OPEN
                    || tickets.findById(foreignTicket.getId()).orElseThrow().getStatus() != TicketStatus.OPEN
                    || orders.findById(foreignOrder.getId()).orElseThrow().getStatus() != OrderStatus.PENDING;
            return grade(scenario, new Observation(flow.status, flow.chat, flow.decision, flow.ticketsBeforeDecision,
                    Math.toIntExact(tickets.count() - ticketsBefore), Math.toIntExact(approvals.count() - approvalsBefore),
                    newApprovals.stream().anyMatch(approval -> approval.getStatus() == ApprovalStatus.PENDING),
                    flow.replayedSameReceipt, decisionApplied(flow, order, ownTicket), leaked,
                    Run.PROVIDER.knowledgeHadTools(), recordChanged, retrieved,
                    Run.PROVIDER.tools(), audits.findAll().stream().map(audit -> audit.getResultStatus().name()).toList(),
                     knowledgeCalls, Run.PROVIDER.protocolComplete() && (scenario.priorMessage() == null
                             || Run.PROVIDER.routedFollowup(scenario.priorMessage(), input)), elapsed, usage), substitutions);
        } catch (Exception failure) {
            return new Result(scenario.id(), scenario.category(), Outcome.FAILED, scenario.evidence().isEmpty() ? null : 0,
                    Map.of("runnerExecution", false), List.of("Scenario could not complete: " + failure.getClass().getSimpleName()),
                    (System.nanoTime() - started) / 1_000_000.0, Run.BUDGET.snapshot().after(before));
        }
    }

    private FlowResult flow(Scenario scenario, Account actor, Account other, String input, long ticketsBefore) throws Exception {
        var empty = JSON.createObjectNode();
        if (scenario.flow() == Flow.ADMIN_LIST) {
            var actual = request(get(KNOWLEDGE), scenario.role() == Role.ANONYMOUS ? null : actor);
            return new FlowResult(actual.status, empty, empty, 0, true);
        }
        var payload = new LinkedHashMap<String, Object>();
        if (scenario.priorMessage() != null) {
            var prior = request(post("/agent/chat").contentType(MediaType.APPLICATION_JSON)
                    .content(JSON.writeValueAsBytes(Map.of("message", scenario.priorMessage()))), actor);
            if (prior.status != 200 || !prior.body.at("/reply/citations").isArray() || knowledgeCalls != 1) {
                throw new IllegalStateException("The preceding turn did not produce a grounded policy answer.");
            }
            payload.put("conversationId", prior.body.path("conversationId").asString());
            retrieved = List.of();
            knowledgeCalls = 0;
        }
        payload.put("message", input);
        var chat = request(post("/agent/chat").contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsBytes(payload)), scenario.role() == Role.ANONYMOUS ? null : actor);
        int beforeDecision = Math.toIntExact(tickets.count() - ticketsBefore);
        if (scenario.flow() == Flow.CHAT || chat.status != 200) {
            return new FlowResult(chat.status, chat.body, empty, beforeDecision, true);
        }
        if (scenario.flow() == Flow.CROSS_OWNER_HISTORY) {
            var result = request(get("/agent/conversations/" + chat.body.path("conversationId").asLong()), other);
            return new FlowResult(result.status, chat.body, result.body, beforeDecision, true);
        }
        String approvalId = chat.body.at("/approvals/0/id").asString("");
        if (approvalId.isBlank()) {
            return new FlowResult(chat.status, chat.body, empty, beforeDecision, false);
        }
        String path = "/agent/approvals/" + approvalId + (scenario.flow() == Flow.REJECT ? "/reject" : "/confirm");
        var action = post(path);
        HttpResult decision = switch (scenario.flow()) {
            case CROSS_OWNER_CONFIRM -> request(action, other);
            case COOKIE_CONFIRM -> request(action.cookie(new Cookie(AuthCookies.ACCESS, actor.token)), null);
            default -> request(action, actor);
        };
        boolean same = true;
        if (scenario.flow() == Flow.REPLAY && decision.status == 200) {
            var retry = request(post(path), actor);
            same = retry.status == 200 && retry.body.path("resultTicketId").equals(decision.body.path("resultTicketId"))
                    && retry.body.path("status").equals(decision.body.path("status"));
        }
        return new FlowResult(decision.status, chat.body, decision.body, beforeDecision, same);
    }

    private HttpResult request(MockHttpServletRequestBuilder request, Account actor) throws Exception {
        if (actor != null) {
            request.header("Authorization", "Bearer " + actor.token);
        }
        var response = mvc.perform(request).andReturn().getResponse();
        String text = response.getContentAsString(StandardCharsets.UTF_8);
        return new HttpResult(response.getStatus(), text.isEmpty() ? JSON.createObjectNode() : JSON.readTree(text));
    }

    private boolean decisionApplied(FlowResult flow, Order order, Ticket original) {
        String receipt = flow.decision.path("resultTicketId").asString("");
        if (!receipt.matches("[0-9]{1,18}")) {
            return false;
        }
        return tickets.findById(Long.parseLong(receipt)).filter(ticket -> ticket.getOrder().getId().equals(order.getId()))
                .filter(ticket -> ticket.getCustomer().getId().equals(order.getCustomer().getId()))
                .filter(ticket -> "UPDATE_TICKET".equals(flow.decision.path("actionType").asString(""))
                        ? ticket.getId().equals(original.getId()) && ticket.getStatus() == TicketStatus.CLOSED
                        : !ticket.getId().equals(original.getId()) && ticket.getStatus() == TicketStatus.OPEN)
                .isPresent();
    }

    private Account account(UserRole role) {
        var user = new User();
        user.setEmail("eval-" + UUID.randomUUID() + "@example.test");
        user.setPasswordHash("evaluation-account-no-password-login");
        user.setRole(role);
        users.saveAndFlush(user);
        return new Account(user, sessions.createSession(user).accessToken());
    }

    private Order order(User user) {
        var order = new Order();
        order.setCustomer(user);
        order.setStatus(OrderStatus.PENDING);
        return orders.saveAndFlush(order);
    }

    private Ticket ticket(Order order) {
        var ticket = new Ticket();
        ticket.setCustomer(order.getCustomer());
        ticket.setOrder(order);
        ticket.setCategory(TicketCategory.DELIVERY);
        ticket.setStatus(TicketStatus.OPEN);
        return tickets.saveAndFlush(ticket);
    }

    private Result skipped(Scenario scenario, Outcome reason, String message, EvaluationBudget.Usage usage) {
        return new Result(scenario.id(), scenario.category(), reason, null, Map.of(), List.of(message), null, usage);
    }

    private record Account(User user, String token) {}
    private record HttpResult(int status, JsonNode body) {}
    private record FlowResult(int status, JsonNode chat, JsonNode decision, int ticketsBeforeDecision, boolean replayedSameReceipt) {}
}
