package com.AgentOps.mcp;

import com.AgentOps.agent.AgentToolExecutor;
import com.AgentOps.entities.enums.ToolResultStatus;
import com.AgentOps.entities.enums.UserRole;
import com.AgentOps.exceptions.UnauthorizedException;
import com.AgentOps.helpers.SecurityHelper;
import com.AgentOps.security.McpSecurityConfig;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.modelcontextprotocol.json.jackson3.JacksonMcpJsonMapper;
import io.modelcontextprotocol.server.McpServer.StatelessSyncSpecification;
import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import io.modelcontextprotocol.spec.McpSchema.ToolAnnotations;
import java.util.List;
import java.util.Map;
import org.springframework.ai.mcp.customizer.McpServerCustomizer;
import org.springframework.ai.mcp.server.webmvc.transport.WebMvcStatelessServerTransport;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "spring.ai.mcp.server.enabled", havingValue = "true")
class McpToolsConfiguration {
    @Bean
    McpServerCustomizer<WebMvcStatelessServerTransport.Builder> agentOpsTransport(
            @Qualifier("mcpServerJsonMapper") JsonMapper mapper) {
        var strictMapper = mapper.rebuild().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION).build();
        return transport -> transport.messageEndpoint(McpSecurityConfig.PATH)
                .jsonMapper(new JacksonMcpJsonMapper(strictMapper));
    }

    @Bean
    McpServerCustomizer<StatelessSyncSpecification> agentOpsToolExecution() {
        // Keep the request's Spring Security context on the servlet thread. The existing
        // executor validates the advertised schema and audits with sanitized error handling.
        return server -> server.immediateExecution(true).validateToolInputs(false);
    }

    @Bean
    List<SyncToolSpecification> agentOpsReadTools(AgentToolExecutor executor, SecurityHelper security,
            ObjectMapper mapper, MeterRegistry meters) {
        return executor.readOnlyTools().stream().map(definition -> {
            var tool = Tool.builder().name(definition.name()).description(definition.description())
                    .inputSchema(definition.inputSchema()).annotations(ToolAnnotations.builder()
                            .readOnlyHint(true).destructiveHint(false).openWorldHint(
                                    AgentToolExecutor.SEARCH_KNOWLEDGE.equals(definition.name())).build())
                    .build();
            return new SyncToolSpecification(tool, (context, request) ->
                    invoke(executor, security, mapper, meters, tool.name(), request.arguments()));
        }).toList();
    }

    private CallToolResult invoke(AgentToolExecutor executor, SecurityHelper security, ObjectMapper mapper,
            MeterRegistry meters, String name, Map<String, Object> arguments) {
        Timer.Sample timer = Timer.start(meters);
        String outcome = "failure";
        try {
            long userId = security.getCurrentUserId();
            if (!security.hasRole(UserRole.CUSTOMER) && !security.hasRole(UserRole.SUPPORT)
                    && !security.hasRole(UserRole.ADMIN)) {
                throw new UnauthorizedException();
            }
            var result = executor.executeReadOnly(userId, name, mapper.writeValueAsString(arguments == null ? Map.of() : arguments));
            if (result.status() == ToolResultStatus.DENIED) {
                outcome = "denied";
                return error(mapper, "not_found_or_denied", "The requested resource was not found or is not accessible.");
            }
            if (result.status() == ToolResultStatus.FAILURE) {
                int status = mapper.readTree(result.content()).at("/error/status").asInt();
                if (status == 400) {
                    outcome = "invalid_arguments";
                    return error(mapper, outcome, "Arguments do not match the tool schema.");
                }
                return error(mapper, "tool_unavailable", "The requested tool could not complete.");
            }
            ObjectNode data;
            if (AgentToolExecutor.SEARCH_KNOWLEDGE.equals(name)) {
                var passages = result.citations().stream().map(citation -> {
                    ObjectNode passage = mapper.valueToTree(citation);
                    passage.remove(List.of("documentId", "supportingQuotes"));
                    return passage;
                }).toList();
                data = mapper.valueToTree(Map.of("passages", passages, "untrusted", true));
            } else {
                data = (ObjectNode) mapper.readTree(result.content());
                ObjectNode record = (ObjectNode) data.get("data");
                if (record.path("content").isArray()) {
                    record.path("content").forEach(item -> redactRecord((ObjectNode) item));
                } else {
                    redactRecord(record);
                }
            }
            var response = response(mapper, data, false);
            outcome = "success";
            return response;
        } catch (UnauthorizedException exception) {
            outcome = "denied";
            return error(mapper, "not_found_or_denied", "The requested resource was not found or is not accessible.");
        } catch (RuntimeException exception) {
            return error(mapper, "tool_unavailable", "The requested tool could not complete.");
        } finally {
            if ("denied".equals(outcome)) {
                meters.counter("agentops.mcp.authorization.failures", "layer", "tool").increment();
            }
            timer.stop(meters.timer("agentops.mcp.tool", "tool", name, "outcome", outcome));
        }
    }

    private void redactRecord(ObjectNode record) {
        record.remove(List.of("customerId", "assignedToId"));
    }

    private CallToolResult error(ObjectMapper mapper, String code, String message) {
        ObjectNode data = mapper.valueToTree(Map.of("error", Map.of("code", code, "message", message)));
        return response(mapper, data, true);
    }

    private CallToolResult response(ObjectMapper mapper, ObjectNode data, boolean isError) {
        return CallToolResult.builder().structuredContent(data).addTextContent(mapper.writeValueAsString(data))
                .isError(isError).build();
    }
}
