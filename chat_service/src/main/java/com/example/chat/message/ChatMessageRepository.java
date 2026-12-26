package com.example.chat.message;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ChatMessageRepository extends JpaRepository<ChatMessage, Long> {
    List<ChatMessage> findByGroupIdOrderByIdDesc(UUID groupId, Pageable pageable);

    List<ChatMessage> findByGroupIdAndIdGreaterThanOrderByIdAsc(UUID groupId, Long afterId, Pageable pageable);

    List<ChatMessage> findByGroupIdAndIdLessThanOrderByIdDesc(UUID groupId, Long beforeId, Pageable pageable);

    Optional<ChatMessage> findByEventId(UUID eventId);

    Optional<ChatMessage> findByGroupIdAndMessageTypeAndReferenceId(
            UUID groupId, MessageType messageType, UUID referenceId);

    @Query("""
            SELECT m FROM ChatMessage m
            WHERE m.id IN (
                SELECT MAX(m2.id) FROM ChatMessage m2
                WHERE m2.groupId IN :groupIds
                GROUP BY m2.groupId
            )
            """)
    List<ChatMessage> findLatestByGroupIds(@Param("groupIds") Collection<UUID> groupIds);
}
