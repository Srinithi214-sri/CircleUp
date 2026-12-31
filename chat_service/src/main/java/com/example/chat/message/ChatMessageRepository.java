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
    interface UnreadGroupCount {
        UUID getGroupId();
        long getUnreadCount();
    }

    List<ChatMessage> findByGroupIdOrderByIdDesc(UUID groupId, Pageable pageable);

    List<ChatMessage> findByGroupIdAndIdGreaterThanOrderByIdAsc(UUID groupId, Long afterId, Pageable pageable);

    List<ChatMessage> findByGroupIdAndIdLessThanOrderByIdDesc(UUID groupId, Long beforeId, Pageable pageable);

    Optional<ChatMessage> findByEventId(UUID eventId);

    Optional<ChatMessage> findByGroupIdAndMessageTypeAndReferenceId(
            UUID groupId, MessageType messageType, UUID referenceId);

    Optional<ChatMessage> findByGroupIdAndSenderIdAndClientMessageId(
            UUID groupId, UUID senderId, String clientMessageId);

    @Query("""
            SELECT m FROM ChatMessage m
            WHERE m.id IN (
                SELECT MAX(m2.id) FROM ChatMessage m2
                WHERE m2.groupId IN :groupIds
                GROUP BY m2.groupId
            )
            """)
    List<ChatMessage> findLatestByGroupIds(@Param("groupIds") Collection<UUID> groupIds);

    @Query("""
            SELECT m.groupId AS groupId, COUNT(m.id) AS unreadCount
            FROM ChatMessage m
            LEFT JOIN ChatGroupReadState r
              ON r.groupId = m.groupId AND r.userId = :userId
            WHERE m.groupId IN :groupIds
              AND m.senderId <> :userId
              AND m.deletedAt IS NULL
              AND m.messageType <> com.example.chat.message.MessageType.SYSTEM
              AND m.id > COALESCE(r.lastReadMessageId, 0)
            GROUP BY m.groupId
            """)
    List<UnreadGroupCount> countUnreadByGroupIds(@Param("userId") UUID userId,
                                                 @Param("groupIds") Collection<UUID> groupIds);

    @Query(value = """
            SELECT * FROM chat_messages
            WHERE group_id IN (:groupIds)
              AND deleted_at IS NULL
              AND search_vector @@ plainto_tsquery('english', :query)
            ORDER BY ts_rank(search_vector, plainto_tsquery('english', :query)) DESC, id DESC
            LIMIT :limit OFFSET :offset
            """, nativeQuery = true)
    List<ChatMessage> searchInGroups(@Param("groupIds") Collection<UUID> groupIds,
                                     @Param("query") String query,
                                     @Param("limit") int limit,
                                     @Param("offset") int offset);
}
