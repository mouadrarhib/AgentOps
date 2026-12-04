package com.AgentOps.dto.response;

import com.AgentOps.agent.TicketAction;
import com.AgentOps.entities.enums.ApprovalStatus;
import java.time.Instant;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

public record AgentApprovalResponse(UUID id, Long messageId, TicketAction.Type actionType, JsonNode arguments,
                                    ApprovalStatus status, Instant expiresAt, String resultTicketId) {
}
