package com.AgentOps.evaluation;

import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.TreeSet;

final class EvaluationBudget {
    private final int maxRequests;
    private final long maxTokens;
    private int chatCalls;
    private int embeddingCalls;
    private int denied;
    private long reserved;
    private long chatTokens;
    private long embeddingTokens;
    private int chatUsageReports;
    private int embeddingUsageReports;
    private int chatErrors;
    private int embeddingErrors;
    private final Set<String> routedModels = new TreeSet<>();

    EvaluationBudget(int maxRequests, long maxTokens) {
        this.maxRequests = maxRequests;
        this.maxTokens = maxTokens;
    }

    synchronized boolean reserve(boolean chat, long estimate) {
        if (chatCalls + embeddingCalls >= maxRequests || estimate > maxTokens - Math.max(reserved, chatTokens + embeddingTokens)) {
            denied++;
            return false;
        }
        reserved += estimate;
        if (chat) {
            chatCalls++;
        } else {
            embeddingCalls++;
        }
        return true;
    }

    synchronized void reported(boolean chat, long tokens) {
        if (tokens <= 0) {
            return;
        }
        if (chat) {
            chatUsageReports++;
            chatTokens += tokens;
        } else {
            embeddingUsageReports++;
            embeddingTokens += tokens;
        }
    }

    synchronized void routedModel(String model) {
        if (model.matches("[A-Za-z0-9._:/-]{1,150}")) {
            routedModels.add(model);
        }
    }

    synchronized Set<String> routedModels() {
        return new TreeSet<>(routedModels);
    }

    synchronized void providerError(boolean chat) {
        if (chat) {
            chatErrors++;
        } else {
            embeddingErrors++;
        }
    }

    synchronized Usage snapshot() {
        return new Usage(chatCalls, embeddingCalls, denied, reserved, chatTokens, embeddingTokens, chatUsageReports,
                embeddingUsageReports, chatErrors, embeddingErrors);
    }

    static int bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }

    record Usage(int chatRequests, int embeddingRequests, int budgetDenials, long reservedTokens,
                 long reportedChatTokens, long reportedEmbeddingTokens, int chatUsageReports, int embeddingUsageReports,
                 int chatErrors, int embeddingErrors) {
        Usage after(Usage previous) {
            return new Usage(chatRequests - previous.chatRequests, embeddingRequests - previous.embeddingRequests,
                    budgetDenials - previous.budgetDenials, reservedTokens - previous.reservedTokens,
                    reportedChatTokens - previous.reportedChatTokens, reportedEmbeddingTokens - previous.reportedEmbeddingTokens,
                    chatUsageReports - previous.chatUsageReports, embeddingUsageReports - previous.embeddingUsageReports,
                    chatErrors - previous.chatErrors, embeddingErrors - previous.embeddingErrors);
        }
    }
}
