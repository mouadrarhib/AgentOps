package com.AgentOps.dto.response;

import com.AgentOps.entities.enums.MessageRole;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class MessageResponse {
    private Long id;

    private Long conversationId;

    private MessageRole role;

    private String content;

    private Instant createdAt;

    private String ticketHelpOrderId;

    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    private List<KnowledgeCitation> citations;
}
