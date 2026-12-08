package com.AgentOps.entities;

import jakarta.persistence.*;
import com.AgentOps.dto.response.KnowledgeCitation;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import com.AgentOps.entities.enums.MessageRole;
import com.AgentOps.entities.enums.TicketCategory;
import java.time.Instant;
import java.util.List;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "messages", indexes = @Index(name = "idx_messages_conversation_id", columnList = "conversation_id"))
public class Message extends BaseEntity {
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "conversation_id", nullable = false)
    private Conversation conversation;

    @Enumerated(EnumType.STRING)
    @Column(name = "role", nullable = false, length = 32)
    private MessageRole role;

    @Column(nullable = false, columnDefinition = "text")
    private String content;

    @Column(name = "ticket_help_order_id", updatable = false)
    private Long ticketHelpOrderId;

    @Enumerated(EnumType.STRING)
    @Column(name = "ticket_help_category", length = 32, updatable = false)
    private TicketCategory ticketHelpCategory;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "knowledge_citations", columnDefinition = "jsonb", updatable = false)
    private List<KnowledgeCitation> knowledgeCitations;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
}
