package com.example.chat.attachment;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

@Entity
@Table(name = "chat_message_attachments",
        uniqueConstraints = @UniqueConstraint(name = "uk_chat_message_attachments_message_media",
                columnNames = {"message_id", "media_id"}),
        indexes = {
                @Index(name = "idx_chat_message_attachments_message", columnList = "message_id"),
                @Index(name = "idx_chat_message_attachments_media", columnList = "media_id")
        })
public class ChatMessageAttachment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "message_id", nullable = false, updatable = false)
    private Long messageId;

    @Column(name = "media_id", nullable = false, updatable = false)
    private UUID mediaId;

    @Column(name = "content_type", nullable = false, length = 100, updatable = false)
    private String contentType;

    @Column(name = "size_bytes", nullable = false, updatable = false)
    private long sizeBytes;

    @Column(name = "original_filename", nullable = false, length = 255, updatable = false)
    private String originalFilename;

    @Column(name = "has_thumbnail", nullable = false, updatable = false)
    private boolean hasThumbnail;

    protected ChatMessageAttachment() {
    }

    public ChatMessageAttachment(Long messageId, UUID mediaId, String contentType,
                                 long sizeBytes, String originalFilename, boolean hasThumbnail) {
        this.messageId = messageId;
        this.mediaId = mediaId;
        this.contentType = contentType;
        this.sizeBytes = sizeBytes;
        this.originalFilename = originalFilename;
        this.hasThumbnail = hasThumbnail;
    }

    public AttachmentResponse toResponse() {
        return new AttachmentResponse(mediaId, contentType, sizeBytes, originalFilename, hasThumbnail);
    }

    public Long getId() { return id; }
    public Long getMessageId() { return messageId; }
    public UUID getMediaId() { return mediaId; }
    public String getContentType() { return contentType; }
    public long getSizeBytes() { return sizeBytes; }
    public String getOriginalFilename() { return originalFilename; }
    public boolean isHasThumbnail() { return hasThumbnail; }
}
