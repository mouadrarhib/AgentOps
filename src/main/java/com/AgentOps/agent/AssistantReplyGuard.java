package com.AgentOps.agent;

import java.util.regex.Pattern;

/** Detects recognizable planning text that a provider put in the public content field. */
public final class AssistantReplyGuard {
    public static final String UNFINISHED_REPLY = "I couldn’t finish that reply. Please try again.";

    private static final Pattern INTERNAL_CONTENT = Pattern.compile(
            "<\\s*/?\\s*(?:think|thinking|analysis|reasoning)\\b"
                    + "|\\b(?:offer_ticket_help|get_order|list_orders|get_ticket|list_tickets|create_ticket|update_ticket)\\b"
                    + "|(?m)^\\h*(?:per (?:the |my )?(?:system )?instructions[,.:]|the user keeps repeating\\b"
                    + "|(?:internal (?:reasoning|analysis)|chain of thought):)",
            Pattern.CASE_INSENSITIVE);

    private AssistantReplyGuard() {}

    public static boolean isInternalDraft(String content) {
        return content != null && INTERNAL_CONTENT.matcher(content).find();
    }
}
