package com.AgentOps.agent;

import com.AgentOps.dto.request.AgentChatRequest;
import com.AgentOps.dto.request.CreateTicketRequest;
import com.AgentOps.dto.response.*;
import com.AgentOps.entities.Conversation;
import com.AgentOps.entities.Message;
import com.AgentOps.entities.enums.MessageRole;
import com.AgentOps.entities.enums.TicketCategory;
import com.AgentOps.exceptions.ConflictException;
import com.AgentOps.exceptions.ResourceNotFoundException;
import com.AgentOps.helpers.UserHelper;
import com.AgentOps.repositories.ConversationRepository;
import com.AgentOps.repositories.MessageRepository;
import com.AgentOps.services.AgentApprovalService;
import com.AgentOps.services.TicketService;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.UserMessage;
import tools.jackson.databind.ObjectMapper;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
public class ConversationStore {
    private final ConversationRepository conversations;
    private final MessageRepository messages;
    private final UserHelper users;
    private final DeepSeekProperties properties;
    private final AgentApprovalService approvals;
    private final TicketService tickets;
    private final ObjectMapper mapper;

    public ConversationStore(ConversationRepository conversations, MessageRepository messages,
                             UserHelper users, DeepSeekProperties properties, AgentApprovalService approvals,
                             TicketService tickets, ObjectMapper mapper) {
        this.conversations = conversations;
        this.messages = messages;
        this.users = users;
        this.properties = properties;
        this.approvals = approvals;
        this.tickets = tickets;
        this.mapper = mapper;
    }

    @Transactional
    public Turn begin(Long userId, AgentChatRequest request) {
        Conversation conversation;
        if (request.conversationId() == null) {
            conversation = new Conversation();
            conversation.setUser(users.getUserById(userId));
        } else {
            conversation = ownedForUpdate(request.conversationId(), userId);
            requireIdle(conversation);
        }
        String token = UUID.randomUUID().toString();
        conversation.setProcessingToken(token);
        conversation.setProcessingStartedAt(Instant.now());
        conversations.saveAndFlush(conversation);
        save(conversation, MessageRole.USER, request.message(), null);
        List<Message> recent = new ArrayList<>(messages.findByConversation_Id(conversation.getId(),
                PageRequest.of(0, properties.contextMessages(), Sort.by(Sort.Direction.DESC, "id"))).getContent());
        List<org.springframework.ai.chat.messages.Message> history = new ArrayList<>();
        int characters = 0;
        for (Message message : recent) {
            if (message.getRole() != MessageRole.USER && message.getRole() != MessageRole.ASSISTANT) { continue; }
            // A knowledge answer can paraphrase untrusted evidence; keep it out of future tool-enabled prompts.
            String content = message.getKnowledgeCitations() != null && !message.getKnowledgeCitations().isEmpty()
                    ? "I provided excerpts or an answer from the knowledge base." : message.getContent();
            if (message.getRole() == MessageRole.ASSISTANT && AssistantReplyGuard.isInternalDraft(content)) { continue; }
            if (characters + content.length() > 64000) { break; }
            characters += content.length();
            history.add(message.getRole() == MessageRole.USER ? new UserMessage(content)
                    : AssistantMessage.builder().content(content).build());
        }
        Collections.reverse(history);
        return new Turn(conversation.getId(), userId, token, history);
    }

    @Transactional(readOnly = true)
    public void requireActive(Turn turn) {
        Conversation conversation = conversations.findByIdAndUser_Id(turn.conversationId(), turn.userId())
                .orElseThrow(() -> new ResourceNotFoundException("Conversation", turn.conversationId()));
        if (!turn.token().equals(conversation.getProcessingToken())) {
            throw new ConflictException("This conversation turn is no longer active.");
        }
    }

    @Transactional
    public AgentChatResponse finish(Turn turn, String content, int toolCalls, Set<TicketAction> actions,
            CreateTicketRequest ticketHelpOffer, List<KnowledgeCitation> citations) {
        Conversation conversation = ownedForUpdate(turn.conversationId(), turn.userId());
        if (!turn.token().equals(conversation.getProcessingToken())) {
            throw new ConflictException("This conversation turn is no longer active.");
        }
        return publishReply(conversation, content, toolCalls, actions, ticketHelpOffer, citations);
    }

    @Transactional
    public AgentChatResponse prepareTicket(Long userId, Long conversationId, Long offerId) {
        Conversation conversation = ownedForUpdate(conversationId, userId);
        requireIdle(conversation);
        Message offer = messages.findFirstByConversation_IdAndRoleOrderByIdDesc(conversationId, MessageRole.ASSISTANT)
                .filter(message -> message.getId().equals(offerId) && message.getTicketHelpOrderId() != null)
                .orElseThrow(() -> new ConflictException("That ticket offer is no longer current."));
        var request = new CreateTicketRequest(offer.getTicketHelpOrderId(),
                Objects.requireNonNullElse(offer.getTicketHelpCategory(), TicketCategory.OTHER));
        tickets.checkCreateTicket(request);
        var action = new TicketAction(TicketAction.Type.CREATE_TICKET, mapper.writeValueAsString(request));
        save(conversation, MessageRole.USER, "Prepare a support ticket draft.", null);
        return publishReply(conversation, "Your ticket draft is ready. Review it below before submitting.", 0, Set.of(action), null, List.of());
    }

    private AgentChatResponse publishReply(Conversation conversation, String content, int toolCalls,
            Set<TicketAction> actions, CreateTicketRequest ticketHelpOffer, List<KnowledgeCitation> citations) {
        Message message = save(conversation, MessageRole.ASSISTANT, content, ticketHelpOffer, citations);
        List<AgentApprovalResponse> published = approvals.publish(message, actions);
        clearTurn(conversation);
        return new AgentChatResponse(conversation.getId(), messageResponse(message), toolCalls, published);
    }

    @Transactional
    public void release(Turn turn) {
        conversations.findForUpdate(turn.conversationId(), turn.userId()).ifPresent(conversation -> {
            if (turn.token().equals(conversation.getProcessingToken())) { clearTurn(conversation); }
        });
    }

    @Transactional(readOnly = true)
    public ConversationPageResponse list(Long userId, int page, int size) {
        var result = conversations.findByUser_Id(userId, PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "id")));
        return new ConversationPageResponse(result.getContent().stream().map(this::conversationResponse).toList(),
                result.getNumber(), result.getSize(), result.getTotalElements(), result.getTotalPages());
    }

    @Transactional(readOnly = true)
    public ConversationDetailResponse detail(Long userId, Long id, int page, int size) {
        Conversation conversation = conversations.findByIdAndUser_Id(id, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Conversation", id));
        var result = messages.findByConversation_Id(id, PageRequest.of(page, size, Sort.by(Sort.Direction.ASC, "id")));
        var pageMessages = result.getContent().stream().map(this::messageResponse).toList();
        return new ConversationDetailResponse(conversationResponse(conversation), pageMessages, result.getNumber(), result.getSize(),
                result.getTotalElements(), result.getTotalPages(),
                approvals.forReplies(userId, pageMessages.stream().map(MessageResponse::getId).toList()));
    }

    private Message save(Conversation conversation, MessageRole role, String content, CreateTicketRequest ticketHelpOffer) {
        return save(conversation, role, content, ticketHelpOffer, List.of());
    }

    private Message save(Conversation conversation, MessageRole role, String content, CreateTicketRequest ticketHelpOffer,
            List<KnowledgeCitation> citations) {
        Message message = new Message();
        message.setConversation(conversation);
        message.setRole(role);
        message.setContent(content);
        if (!citations.isEmpty()) {
            message.setKnowledgeCitations(citations);
        }
        if (ticketHelpOffer != null) {
            message.setTicketHelpOrderId(ticketHelpOffer.orderId());
            message.setTicketHelpCategory(ticketHelpOffer.category());
        }
        return messages.saveAndFlush(message);
    }

    private Conversation ownedForUpdate(Long id, Long userId) {
        return conversations.findForUpdate(id, userId).orElseThrow(() -> new ResourceNotFoundException("Conversation", id));
    }

    private void requireIdle(Conversation conversation) {
        if (conversation.getProcessingToken() != null && conversation.getProcessingStartedAt() != null
                && conversation.getProcessingStartedAt().plusSeconds(properties.turnLeaseSeconds()).isAfter(Instant.now())) {
            throw new ConflictException("A reply is already being generated for this conversation.");
        }
    }

    private void clearTurn(Conversation conversation) {
        conversation.setProcessingToken(null);
        conversation.setProcessingStartedAt(null);
        conversations.saveAndFlush(conversation);
    }

    private ConversationResponse conversationResponse(Conversation conversation) {
        return new ConversationResponse(conversation.getId(), conversation.getUser().getId(), conversation.getCreatedAt());
    }

    private MessageResponse messageResponse(Message message) {
        String content = message.getContent();
        if (message.getRole() == MessageRole.ASSISTANT && AssistantReplyGuard.isInternalDraft(content)) {
            content = AssistantReplyGuard.UNFINISHED_REPLY;
        }
        return new MessageResponse(message.getId(), message.getConversation().getId(), message.getRole(),
                content, message.getCreatedAt(), Objects.toString(message.getTicketHelpOrderId(), null), message.getKnowledgeCitations());
    }

    public record Turn(Long conversationId, Long userId, String token,
                       List<org.springframework.ai.chat.messages.Message> history) {
    }
}
