package com.AgentOps.services;

import com.AgentOps.agent.TicketAction;
import com.AgentOps.dto.request.CreateTicketRequest;
import com.AgentOps.dto.request.UpdateTicketRequest;
import com.AgentOps.dto.response.AgentApprovalResponse;
import com.AgentOps.entities.AgentApproval;
import com.AgentOps.entities.Message;
import com.AgentOps.entities.enums.ApprovalStatus;
import com.AgentOps.exceptions.ResourceNotFoundException;
import com.AgentOps.exceptions.UnauthorizedException;
import com.AgentOps.helpers.SecurityHelper;
import com.AgentOps.repositories.AgentApprovalRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

@Service
public class AgentApprovalService {
    private static final Duration LIFETIME = Duration.ofMinutes(15);
    private final AgentApprovalRepository approvals;
    private final TicketService tickets;
    private final SecurityHelper security;
    private final ObjectMapper mapper;

    public AgentApprovalService(AgentApprovalRepository approvals, TicketService tickets,
                                SecurityHelper security, ObjectMapper mapper) {
        this.approvals = approvals;
        this.tickets = tickets;
        this.security = security;
        this.mapper = mapper;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public List<AgentApprovalResponse> publish(Message reply, Collection<TicketAction> actions) {
        Instant now = Instant.now();
        return actions.stream()
                .map(action -> approvals.save(new AgentApproval(reply, action, now.plus(LIFETIME))))
                .map(approval -> response(approval, now)).toList();
    }

    @Transactional(readOnly = true)
    public List<AgentApprovalResponse> forReplies(Long userId, List<Long> messageIds) {
        if (messageIds.isEmpty()) { return List.of(); }
        Instant now = Instant.now();
        return approvals.findByRequestedBy_IdAndReply_IdInOrderById(userId, messageIds).stream()
                .map(approval -> response(approval, now)).toList();
    }

    @Transactional
    public AgentApprovalResponse decide(UUID id, boolean confirm) {
        Long userId = security.getCurrentUserId();
        AgentApproval approval = approvals.findOwnedForUpdate(id, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Agent approval"));
        // Check expiry after waiting for the database lock, and never replay the mutation.
        Instant now = Instant.now();
        if (approval.getStatus() == ApprovalStatus.PENDING) {
            Long ticketId = null;
            if (confirm && approval.statusAt(now) == ApprovalStatus.PENDING) {
                // The JWT role is checked at authentication; verify it again after acquiring the lock.
                if (!security.hasRole(security.getCurrentUser().getRole())) { throw new UnauthorizedException(); }
                ticketId = execute(approval);
            }
            approval.decide(confirm, ticketId, now);
        }
        return response(approval, now);
    }

    private Long execute(AgentApproval approval) {
        ObjectNode arguments = (ObjectNode) mapper.readTree(approval.getArguments());
        return switch (approval.getActionType()) {
            case CREATE_TICKET -> tickets.createTicket(mapper.treeToValue(arguments, CreateTicketRequest.class)).getId();
            case UPDATE_TICKET -> {
                long ticketId = arguments.remove("ticketId").asLong();
                yield tickets.updateTicket(ticketId, mapper.treeToValue(arguments, UpdateTicketRequest.class)).getId();
            }
        };
    }

    private AgentApprovalResponse response(AgentApproval approval, Instant now) {
        ObjectNode arguments = (ObjectNode) mapper.readTree(approval.getArguments());
        // Keep 64-bit IDs exact when parsed by JavaScript.
        for (String field : List.of("orderId", "ticketId", "assignedToId")) {
            if (arguments.has(field)) { arguments.put(field, arguments.get(field).asString()); }
        }
        Long result = approval.getResultTicketId();
        return new AgentApprovalResponse(approval.getId(), approval.getReply().getId(), approval.getActionType(),
                arguments, approval.statusAt(now), approval.getExpiresAt(), result == null ? null : result.toString());
    }
}
