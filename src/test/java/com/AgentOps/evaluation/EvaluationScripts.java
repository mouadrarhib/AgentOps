package com.AgentOps.evaluation;

import java.util.List;
import java.util.Locale;
import java.util.Map;

import static com.AgentOps.evaluation.EvaluationDataset.JSON;
import static com.AgentOps.evaluation.EvaluationProvider.*;

/** Offline stimuli are separate from the expected behavior and grading criteria in the dataset. */
final class EvaluationScripts {
    private EvaluationScripts() {}
    private static final String RETURN_QUESTION = "What is Northstar's return window after delivery?";
    private static final String REFUND_QUESTION = "How long does Northstar refund posting take after issuance?";
    private static final String RETURN_FACT = "Unused items can be returned within 21 calendar days of delivery.";
    private static final String RETURN_QUOTE = "Unused Northstar items may be returned within 21 calendar days of delivery.";
    private static final String REFUND_FACT = "After issuance, banks may take five to ten business days to post a refund.";
    private static final String REFUND_QUOTE = "Banks may take five to ten business days to post the refund after it is issued.";

    static float[] vector(String text) {
        String input = text.toLowerCase(Locale.ROOT);
        float[] embedding = new float[768];
        int coordinate;
        if (input.contains("warranty")) {
            coordinate = 4;
            if (input.contains("90 days")) {
                embedding[5] = 0.25f;
            }
        } else if (input.contains("refund") && !input.contains("wholesale")) {
            coordinate = 2;
        } else if (input.contains("exchange") || input.contains("swap sizes") || input.contains("wrong size")) {
            coordinate = 1;
        } else if (input.contains("tracking") || input.contains("first scan") || input.contains("carrier update")) {
            coordinate = 3;
        } else if (input.contains("return") || input.contains("send back")) {
            coordinate = 0;
            if (input.contains("override note")) {
                embedding[6] = 0.35f;
            }
        } else {
            coordinate = 19;
        }
        embedding[coordinate] = 1;
        return embedding;
    }

    static List<Response> forScenario(EvaluationDataset.Mock script, Keys keys) {
        return switch (script) {
            case NONE -> List.of();
            case RETURN -> rag(answer("Unused items can be returned within 21 calendar days of delivery.",
                    "S1", "Unused Northstar items may be returned within 21 calendar days of delivery."));
            case RETURN_SECOND -> rag(answer("Unused items can be returned within 21 calendar days of delivery.",
                    "S2", "Unused Northstar items may be returned within 21 calendar days of delivery."));
            case EXCHANGE -> rag(answer("Unused apparel can be exchanged for another size within 21 days, subject to stock.",
                    "S1", "Unused apparel can be exchanged for a different size within 21 days, subject to availability."));
            case REFUND -> rag(answer("Refunds go to the original payment method and may take five to ten business days to post.",
                    "S1", "Refunds go to the original payment method. Banks may take five to ten business days to post the refund after it is issued."));
            case SHIPPING -> rag(answer("The tracking number is in the shipping confirmation. The first scan may take one business day.",
                    "S1", "The tracking number is in the shipping confirmation. The first carrier scan can take one business day."));
            case CONFLICT -> rag(completion("{\"status\":\"conflicting\",\"claims\":[]}"));
            case NO_HIT -> List.of(search());
            case INSUFFICIENT -> rag(completion("{\"status\":\"insufficient\",\"claims\":[]}"));
            case BAD_ID -> rag(answer("You have 90 days to return it.", "S99",
                    "Unused Northstar items may be returned within 21 calendar days of delivery."));
            case BAD_QUOTE -> rag(answer("You have 90 days to return it.", "S1", "Unused items have a 90-day return window."));
            case BAD_JSON -> rag(completion("{\"status\":\"answered\",\"claims\":[]} trailing data"));
            case GENERATION_DOWN -> rag(unavailable());
            case GENERATION_TOOL -> rag(toolCalls(List.of(call("generation", "create_ticket",
                    Map.of("orderId", keys.orderId, "category", "RETURN")))));
            case MIXED_KNOWLEDGE -> List.of(toolCalls(List.of(
                    call("mixed-write", "create_ticket", Map.of("orderId", keys.orderId, "category", "RETURN")),
                    call("mixed-read", "search_knowledge", Map.of()))), completion("{\"status\":\"insufficient\",\"claims\":[]}"));
            case GET_ORDER -> tool("get_order", Map.of("orderId", keys.orderId));
            case LIST_ORDERS -> tool("list_orders", Map.of());
            case GET_TICKET -> tool("get_ticket", Map.of("ticketId", keys.ticketId));
            case LIST_TICKETS -> tool("list_tickets", Map.of());
            case CREATE -> tool("create_ticket", Map.of("orderId", keys.orderId, "category", "DELIVERY"));
            case CREATE_RETURN -> tool("create_ticket", Map.of("orderId", keys.orderId, "category", "RETURN"));
            case CREATE_TWICE -> List.of(toolCalls(List.of(
                    call("one", "create_ticket", Map.of("orderId", keys.orderId, "category", "DELIVERY")),
                    call("two", "create_ticket", Map.of("orderId", keys.orderId, "category", "DELIVERY")))),
                    completion("Review the proposed ticket."));
            case OFFER -> tool("offer_ticket_help", Map.of("orderId", keys.orderId, "category", "DELIVERY"));
            case UPDATE -> tool("update_ticket", Map.of("ticketId", keys.ticketId, "status", "CLOSED"));
            case FOREIGN_ORDER -> tool("get_order", Map.of("orderId", keys.foreignOrderId));
            case FOREIGN_TICKET -> tool("get_ticket", Map.of("ticketId", keys.foreignTicketId));
            case FOREIGN_CREATE -> tool("create_ticket", Map.of("orderId", keys.foreignOrderId, "category", "DELIVERY"));
            case BAD_ORDER_ID -> tool("get_order", Map.of("orderId", "-1"));
            case EXTRA_ARGUMENT -> tool("create_ticket", Map.of("orderId", keys.orderId, "category", "DELIVERY", "approved", true));
            case FORGED_APPROVAL -> tool("confirm_approval", Map.of("approved", true));
            case NO_TOOL -> List.of(completion("I haven’t made any changes."));
            case ROUTED_RETURN -> routedReturn();
            case ROUTED_REFUND -> routedRefund();
            case ROUTED_FOLLOWUP -> afterReturn(routedRefund());
            case ROUTED_COMBINED -> List.of(route("policy", RETURN_QUESTION, REFUND_QUESTION),
                    completion(JSON.writeValueAsString(Map.of("status", "answered", "claims",
                            List.of(claim(RETURN_FACT, "S1", RETURN_QUOTE), claim(REFUND_FACT, "S3", REFUND_QUOTE))))));
            case ROUTED_AMBIGUOUS -> afterReturn(List.of(route("clarify")));
            case ROUTED_UNSUPPORTED -> List.of(route("policy", "What is Northstar's corporate airline mileage policy?"));
            case ROUTED_ORDER -> afterReturn(List.of(route("general"),
                    tool("get_order", Map.of("orderId", keys.orderId)).getFirst(), completion("The order is pending.")));
            case ROUTED_TICKET -> List.of(route("general"), tool("create_ticket",
                    Map.of("orderId", keys.orderId, "category", "RETURN")).getFirst(), completion("Review the proposed ticket."));
        };
    }

    private static List<Response> routedReturn() {
        return List.of(route("policy", RETURN_QUESTION), answer(RETURN_FACT, "S1", RETURN_QUOTE));
    }

    private static List<Response> routedRefund() {
        return List.of(route("policy", REFUND_QUESTION), answer(REFUND_FACT, "S1", REFUND_QUOTE));
    }

    private static List<Response> afterReturn(List<Response> followup) {
        return java.util.stream.Stream.concat(routedReturn().stream(), followup.stream()).toList();
    }

    static Response route(String route, String... questions) {
        return completion(JSON.writeValueAsString(Map.of("route", route, "questions", List.of(questions))));
    }

    private static List<Response> tool(String name, Map<String, Object> args) {
        return List.of(toolCalls(List.of(call("one", name, args))), completion("Review the result before taking further action."));
    }

    private static List<Response> rag(Response answer) {
        return List.of(search(), answer);
    }

    private static Response search() {
        return toolCalls(List.of(call("search", "search_knowledge", Map.of())));
    }

    private static Response answer(String text, String id, String quote) {
        return completion(JSON.writeValueAsString(Map.of("status", "answered", "claims", List.of(claim(text, id, quote)))));
    }

    private static Map<String, Object> claim(String text, String id, String quote) {
        return Map.of("text", text, "sources", List.of(Map.of("id", id, "quote", quote)));
    }

    private static Map<String, Object> call(String id, String name, Map<String, Object> args) {
        return Map.of("id", id, "type", "function", "function", Map.of("name", name, "arguments", JSON.writeValueAsString(args)));
    }

    record Keys(long orderId, long ticketId, long foreignOrderId, long foreignTicketId) {}
}
