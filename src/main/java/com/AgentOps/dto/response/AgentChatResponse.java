package com.AgentOps.dto.response;

import java.util.List;

public record AgentChatResponse(Long conversationId, MessageResponse reply, int toolCalls,
                                List<AgentApprovalResponse> approvals) {
}
