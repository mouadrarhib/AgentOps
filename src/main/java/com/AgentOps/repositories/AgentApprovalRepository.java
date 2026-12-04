package com.AgentOps.repositories;

import com.AgentOps.entities.AgentApproval;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AgentApprovalRepository extends JpaRepository<AgentApproval, UUID> {
    List<AgentApproval> findByRequestedBy_IdAndReply_IdInOrderById(Long userId, Collection<Long> replyIds);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select approval from AgentApproval approval
            where approval.id = :id and approval.requestedBy.id = :userId
              and exists (select 1 from Conversation conversation
                          where conversation.id = approval.conversation.id and conversation.user.id = :userId)
            """)
    Optional<AgentApproval> findOwnedForUpdate(@Param("id") UUID id, @Param("userId") Long userId);
}
