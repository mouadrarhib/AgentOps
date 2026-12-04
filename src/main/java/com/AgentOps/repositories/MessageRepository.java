package com.AgentOps.repositories;

import com.AgentOps.entities.Message;
import com.AgentOps.entities.enums.MessageRole;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MessageRepository extends JpaRepository<Message, Long> {
    Page<Message> findByConversation_Id(Long conversationId, Pageable pageable);
    Optional<Message> findFirstByConversation_IdAndRoleOrderByIdDesc(Long conversationId, MessageRole role);
}
