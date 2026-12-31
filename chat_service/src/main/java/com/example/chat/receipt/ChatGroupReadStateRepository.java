package com.example.chat.receipt;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ChatGroupReadStateRepository extends JpaRepository<ChatGroupReadState, ChatGroupReadStateId> {
    List<ChatGroupReadState> findByGroupId(UUID groupId);

    List<ChatGroupReadState> findByUserIdAndGroupIdIn(UUID userId, Collection<UUID> groupIds);

    /**
     * Creates the row or moves its watermarks forward, never back, in one statement. "Delivered" and "read" often
     * arrive together: loading and saving the entity instead would make both insert the same row (one fails),
     * or let the slower one overwrite the newer value. Returns 0 when nothing moved.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(nativeQuery = true, value = """
            INSERT INTO chat_group_read_state AS s
                (group_id, user_id, last_delivered_message_id, last_read_message_id, delivered_at, read_at)
            VALUES (:groupId, :userId, :deliveredId, :readId, CAST(:at AS timestamptz),
                    CASE WHEN :readId > 0 THEN CAST(:at AS timestamptz) END)
            ON CONFLICT (group_id, user_id) DO UPDATE SET
                delivered_at = CASE WHEN EXCLUDED.last_delivered_message_id > s.last_delivered_message_id
                                    THEN EXCLUDED.delivered_at ELSE s.delivered_at END,
                read_at = CASE WHEN EXCLUDED.last_read_message_id > s.last_read_message_id
                               THEN EXCLUDED.read_at ELSE s.read_at END,
                last_delivered_message_id = GREATEST(s.last_delivered_message_id, EXCLUDED.last_delivered_message_id),
                last_read_message_id = GREATEST(s.last_read_message_id, EXCLUDED.last_read_message_id)
            WHERE EXCLUDED.last_delivered_message_id > s.last_delivered_message_id
               OR EXCLUDED.last_read_message_id > s.last_read_message_id
            """)
    int advance(@Param("groupId") UUID groupId, @Param("userId") UUID userId,
                @Param("deliveredId") long deliveredId, @Param("readId") long readId, @Param("at") Instant at);
}
