package com.AgentOps.entities;

import com.AgentOps.agent.TicketAction;
import com.AgentOps.entities.enums.ApprovalStatus;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(name = "agent_approvals",
        uniqueConstraints = @UniqueConstraint(name = "uq_agent_approval_proposal", columnNames = {"reply_id", "action_type", "arguments"}))
public class AgentApproval {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "requested_by", nullable = false, updatable = false)
    private User requestedBy;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "conversation_id", nullable = false, updatable = false)
    private Conversation conversation;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "reply_id", nullable = false, updatable = false)
    private Message reply;

    @Enumerated(EnumType.STRING)
    @Column(name = "action_type", nullable = false, updatable = false, length = 32)
    private TicketAction.Type actionType;

    @Column(nullable = false, updatable = false, length = 512)
    private String arguments;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private ApprovalStatus status;

    @Column(nullable = false, updatable = false)
    private Instant expiresAt;

    private Instant decidedAt;

    // Store the result ID as a historical receipt, even if the ticket is later removed.
    private Long resultTicketId;

    public AgentApproval(Message reply, TicketAction action, Instant expiresAt) {
        this.reply = reply;
        this.conversation = reply.getConversation();
        this.requestedBy = conversation.getUser();
        this.actionType = action.type();
        this.arguments = action.arguments();
        this.expiresAt = expiresAt;
        this.status = ApprovalStatus.PENDING;
    }

    public ApprovalStatus statusAt(Instant now) {
        return status == ApprovalStatus.PENDING && !expiresAt.isAfter(now) ? ApprovalStatus.EXPIRED : status;
    }

    public void decide(boolean confirm, Long ticketId, Instant now) {
        if (status != ApprovalStatus.PENDING) { throw new IllegalStateException("Approval already decided."); }
        status = statusAt(now) == ApprovalStatus.EXPIRED ? ApprovalStatus.EXPIRED
                : confirm ? ApprovalStatus.APPROVED : ApprovalStatus.REJECTED;
        resultTicketId = ticketId;
        decidedAt = now;
    }
}
