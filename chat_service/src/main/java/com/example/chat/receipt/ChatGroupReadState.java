package com.example.chat.receipt;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

@Entity
@Table(name = "chat_group_read_state", indexes = {
        @Index(name = "idx_chat_group_read_state_group", columnList = "group_id")
})
@IdClass(ChatGroupReadStateId.class)
public class ChatGroupReadState {

    @Id
    @Column(name = "group_id", nullable = false, updatable = false)
    private UUID groupId;

    @Id
    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "last_delivered_message_id", nullable = false)
    private long lastDeliveredMessageId;

    @Column(name = "last_read_message_id", nullable = false)
    private long lastReadMessageId;

    @Column(name = "delivered_at")
    private Instant deliveredAt;

    @Column(name = "read_at")
    private Instant readAt;

    protected ChatGroupReadState() {
    }

    public ChatGroupReadState(UUID groupId, UUID userId) {
        this.groupId = groupId;
        this.userId = userId;
        this.lastDeliveredMessageId = 0L;
        this.lastReadMessageId = 0L;
    }

    public boolean advanceDelivered(long messageId, Instant at) {
        if (messageId > this.lastDeliveredMessageId) {
            this.lastDeliveredMessageId = messageId;
            this.deliveredAt = at;
            return true;
        }
        return false;
    }

    public boolean advanceRead(long messageId, Instant at) {
        boolean changed = false;
        if (messageId > this.lastReadMessageId) {
            this.lastReadMessageId = messageId;
            this.readAt = at;
            changed = true;
        }
        if (messageId > this.lastDeliveredMessageId) {
            this.lastDeliveredMessageId = messageId;
            this.deliveredAt = at;
            changed = true;
        }
        return changed;
    }

    public UUID getGroupId() { return groupId; }
    public UUID getUserId() { return userId; }
    public long getLastDeliveredMessageId() { return lastDeliveredMessageId; }
    public long getLastReadMessageId() { return lastReadMessageId; }
    public Instant getDeliveredAt() { return deliveredAt; }
    public Instant getReadAt() { return readAt; }
}
