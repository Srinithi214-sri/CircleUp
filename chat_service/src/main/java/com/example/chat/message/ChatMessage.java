package com.example.chat.message;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

@Entity
@Table(name = "chat_messages", indexes = {
        @Index(name = "idx_chat_messages_group_seq", columnList = "group_id, id"),
        @Index(name = "idx_chat_messages_created_at", columnList = "created_at")
})
public class ChatMessage {
    public static final String TOMBSTONE_TEXT = "This message was deleted";

    /** Server-generated monotonic sequence ID used for ordering and cursor pagination. */
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "group_id", nullable = false, updatable = false)
    private UUID groupId;

    @Column(name = "sender_id", nullable = false, updatable = false)
    private UUID senderId;

    @Column(name = "sender_username", nullable = false, length = 100)
    private String senderUsername;

    @Enumerated(EnumType.STRING)
    @Column(name = "message_type", nullable = false, length = 32, updatable = false)
    private MessageType messageType;

    @Column(nullable = false, columnDefinition = "text")
    private String content;

    /** Unique non-null only for EVENT_POLL messages: enforces one poll per event. */
    @Column(name = "event_id", unique = true, updatable = false)
    private UUID eventId;

    /** Referenced domain record ID (expenseId, settlementId, eventId) for activity messages. */
    @Column(name = "reference_id", updatable = false)
    private UUID referenceId;

    /**
     * JSON-encoded structured metadata for activity messages (amount, title, paidBy, etc.).
     * Changed only by {@link #markExpenseDeleted}.
     */
    @Column(name = "metadata", columnDefinition = "text")
    private String metadata;

    /** Optional client-generated correlation key for idempotent send retries and delivery acks. */
    @Column(name = "client_message_id", length = 64, updatable = false)
    private String clientMessageId;

    /** Optional replied-to message ID (validated to be in the same group). */
    @Column(name = "reply_to_message_id", updatable = false)
    private Long replyToMessageId;

    @Column(name = "edited_at")
    private Instant editedAt;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    @Column(name = "deleted_by")
    private UUID deletedBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected ChatMessage() {
    }

    public ChatMessage(UUID groupId, UUID senderId, String senderUsername, String content, Instant createdAt) {
        this(groupId, senderId, senderUsername, MessageType.TEXT, content, null, createdAt);
    }

    public ChatMessage(UUID groupId, UUID senderId, String senderUsername,
                       MessageType messageType, String content, UUID eventId, Instant createdAt) {
        this(groupId, senderId, senderUsername, messageType, content, eventId, null, null, createdAt);
    }

    public ChatMessage(UUID groupId, UUID senderId, String senderUsername,
                       MessageType messageType, String content, UUID eventId,
                       UUID referenceId, String metadata, Instant createdAt) {
        this(groupId, senderId, senderUsername, messageType, content, eventId,
                referenceId, metadata, null, null, createdAt);
    }

    public ChatMessage(UUID groupId, UUID senderId, String senderUsername,
                       MessageType messageType, String content, UUID eventId,
                       UUID referenceId, String metadata,
                       String clientMessageId, Long replyToMessageId, Instant createdAt) {
        this.groupId = groupId;
        this.senderId = senderId;
        this.senderUsername = (senderUsername == null || senderUsername.isBlank())
                ? senderId.toString().substring(0, 8)
                : senderUsername.trim();
        this.messageType = messageType != null ? messageType : MessageType.TEXT;
        this.content = content;
        this.eventId = eventId;
        this.referenceId = referenceId;
        this.metadata = metadata;
        this.clientMessageId = (clientMessageId == null || clientMessageId.isBlank())
                ? null : clientMessageId.trim();
        this.replyToMessageId = replyToMessageId;
        this.createdAt = createdAt;
    }

    @PrePersist
    void setCreatedAtIfMissing() {
        if (createdAt == null) {
            createdAt = Instant.now();
        }
        if (messageType == null) {
            messageType = MessageType.TEXT;
        }
    }

    public void edit(String newContent, Instant at) {
        this.content = newContent;
        this.editedAt = at;
    }

    /**
     * The expense behind this EXPENSE_ACTIVITY card was deleted: the card stays, without the
     * expense's details. Not an edit by the sender, so editedAt is left alone.
     */
    public void markExpenseDeleted(String newContent, String newMetadata) {
        this.content = newContent;
        this.metadata = newMetadata;
    }

    public void softDelete(UUID byUserId, Instant at) {
        this.deletedAt = at;
        this.deletedBy = byUserId;
    }

    public boolean isDeleted() {
        return deletedAt != null;
    }

    public Long getId() { return id; }
    public UUID getGroupId() { return groupId; }
    public UUID getSenderId() { return senderId; }
    public String getSenderUsername() { return senderUsername; }
    public MessageType getMessageType() { return messageType; }
    public String getContent() { return content; }
    public UUID getEventId() { return eventId; }
    public UUID getReferenceId() { return referenceId; }
    public String getMetadata() { return metadata; }
    public String getClientMessageId() { return clientMessageId; }
    public Long getReplyToMessageId() { return replyToMessageId; }
    public Instant getEditedAt() { return editedAt; }
    public Instant getDeletedAt() { return deletedAt; }
    public UUID getDeletedBy() { return deletedBy; }
    public Instant getCreatedAt() { return createdAt; }
}
