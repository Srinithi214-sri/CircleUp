package com.example.chat.attachment;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ChatMessageAttachmentRepository extends JpaRepository<ChatMessageAttachment, Long> {
    List<ChatMessageAttachment> findByMessageIdInOrderByIdAsc(Collection<Long> messageIds);

    List<ChatMessageAttachment> findByMessageIdOrderByIdAsc(Long messageId);
}
