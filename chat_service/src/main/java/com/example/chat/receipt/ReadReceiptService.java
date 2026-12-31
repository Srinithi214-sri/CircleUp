package com.example.chat.receipt;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.chat.exception.ChatException;
import com.example.chat.membership.GroupAccessService;
import com.example.chat.message.ChatMessageRepository;
import com.example.chat.notification.ChatSummaryPublisher;
import com.example.chat.security.AuthenticatedUser;

@Service
public class ReadReceiptService {
    private final ChatGroupReadStateRepository readStateRepository;
    private final ChatMessageRepository messageRepository;
    private final GroupAccessService groupAccessService;
    private final SimpMessagingTemplate messagingTemplate;
    private final ChatSummaryPublisher summaryPublisher;
    private final Clock clock;

    public record ReceiptBroadcastEvent(
            String type,
            UUID groupId,
            UUID userId,
            long lastDeliveredMessageId,
            long lastReadMessageId,
            Instant updatedAt) {
    }

    public record MessageAckEvent(
            String clientMessageId,
            Long messageId,
            UUID groupId,
            String status,
            Instant createdAt) {
    }

    public ReadReceiptService(ChatGroupReadStateRepository readStateRepository,
                              ChatMessageRepository messageRepository,
                              GroupAccessService groupAccessService,
                              SimpMessagingTemplate messagingTemplate,
                              Clock clock) {
        this(readStateRepository, messageRepository, groupAccessService, messagingTemplate, null, clock);
    }

    @Autowired
    public ReadReceiptService(ChatGroupReadStateRepository readStateRepository,
                              ChatMessageRepository messageRepository,
                              GroupAccessService groupAccessService,
                              @Autowired(required = false) SimpMessagingTemplate messagingTemplate,
                              @Autowired(required = false) ChatSummaryPublisher summaryPublisher,
                              Clock clock) {
        this.readStateRepository = readStateRepository;
        this.messageRepository = messageRepository;
        this.groupAccessService = groupAccessService;
        this.messagingTemplate = messagingTemplate;
        this.summaryPublisher = summaryPublisher;
        this.clock = clock;
    }

    @Transactional
    public ReadStateResponse markDelivered(UUID groupId, long messageId, AuthenticatedUser user) {
        groupAccessService.requireMember(groupId, user);
        requireMessageInGroup(groupId, messageId);
        ChatGroupReadState state = readStateRepository.findById(new ChatGroupReadStateId(groupId, user.userId()))
                .orElseGet(() -> new ChatGroupReadState(groupId, user.userId()));
        Instant now = clock.instant();
        boolean changed = state.advanceDelivered(messageId, now);
        ChatGroupReadState saved = readStateRepository.save(state);
        if (changed && messagingTemplate != null) {
            messagingTemplate.convertAndSend("/topic/groups/" + groupId, new ReceiptBroadcastEvent(
                    "DELIVERY_RECEIPT_UPDATED", groupId, user.userId(),
                    saved.getLastDeliveredMessageId(), saved.getLastReadMessageId(), now));
        }
        return ReadStateResponse.from(saved);
    }

    @Transactional
    public ReadStateResponse markRead(UUID groupId, long messageId, AuthenticatedUser user) {
        groupAccessService.requireMember(groupId, user);
        requireMessageInGroup(groupId, messageId);
        ChatGroupReadState state = readStateRepository.findById(new ChatGroupReadStateId(groupId, user.userId()))
                .orElseGet(() -> new ChatGroupReadState(groupId, user.userId()));
        Instant now = clock.instant();
        boolean changed = state.advanceRead(messageId, now);
        ChatGroupReadState saved = readStateRepository.save(state);
        if (changed && messagingTemplate != null) {
            messagingTemplate.convertAndSend("/topic/groups/" + groupId, new ReceiptBroadcastEvent(
                    "READ_RECEIPT_UPDATED", groupId, user.userId(),
                    saved.getLastDeliveredMessageId(), saved.getLastReadMessageId(), now));
        }
        if (changed && summaryPublisher != null) {
            summaryPublisher.publishReadUpdated(user.userId(), groupId, saved.getLastReadMessageId());
        }
        return ReadStateResponse.from(saved);
    }

    @Transactional(readOnly = true)
    public List<ReadStateResponse> getGroupReceipts(UUID groupId, AuthenticatedUser user) {
        groupAccessService.requireMember(groupId, user);
        return readStateRepository.findByGroupId(groupId).stream()
                .map(ReadStateResponse::from)
                .toList();
    }

    private void requireMessageInGroup(UUID groupId, long messageId) {
        if (messageId <= 0) {
            throw new ChatException(HttpStatus.BAD_REQUEST, "INVALID_MESSAGE_ID",
                    "Message ID must be a positive number");
        }
        boolean exists = messageRepository.findById(messageId)
                .filter(m -> groupId.equals(m.getGroupId()))
                .isPresent();
        if (!exists) {
            throw new ChatException(HttpStatus.NOT_FOUND, "MESSAGE_NOT_FOUND",
                    "Message was not found in this group");
        }
    }
}
