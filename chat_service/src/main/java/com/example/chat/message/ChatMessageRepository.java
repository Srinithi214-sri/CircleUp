package com.example.chat.message;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ChatMessageRepository extends JpaRepository<ChatMessage, Long> {
    List<ChatMessage> findByGroupIdOrderByIdDesc(UUID groupId, Pageable pageable);

    List<ChatMessage> findByGroupIdAndIdGreaterThanOrderByIdAsc(UUID groupId, Long afterId, Pageable pageable);

    List<ChatMessage> findByGroupIdAndIdLessThanOrderByIdDesc(UUID groupId, Long beforeId, Pageable pageable);

    Optional<ChatMessage> findByEventId(UUID eventId);
}
