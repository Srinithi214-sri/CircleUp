package com.example.chat.notification;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

import com.example.chat.membership.GroupAccessService;
import com.example.chat.message.MessageResponse;
import com.example.chat.security.AuthenticatedUser;

import jakarta.annotation.PreDestroy;

/**
 * Sends lightweight live sidebar summary events over each user's STOMP /user/queue/summaries:
 * - GROUP_MESSAGE_UPDATED: updates preview, timestamp, group ordering, and unread count for all members
 *   (even those viewing another group, /dashboard, or /calls).
 * - GROUP_READ_UPDATED: clears unread counts across all open tabs belonging to the same user.
 */
@Component
public class ChatSummaryPublisher {
    private static final Logger log = LoggerFactory.getLogger(ChatSummaryPublisher.class);
    public static final String SUMMARIES_QUEUE = "/queue/summaries";

    public record GroupMessageUpdatedEvent(
            String type,
            UUID groupId,
            MessageResponse lastMessage,
            UUID senderId) {
    }

    public record GroupReadUpdatedEvent(
            String type,
            UUID groupId,
            long lastReadMessageId) {
    }

    private final GroupAccessService groupAccessService;
    private final SimpMessagingTemplate messagingTemplate;
    private final ExecutorService executor;

    @Autowired
    public ChatSummaryPublisher(GroupAccessService groupAccessService,
                                @Autowired(required = false) SimpMessagingTemplate messagingTemplate) {
        this(groupAccessService, messagingTemplate, Executors.newFixedThreadPool(2, runnable -> {
            Thread thread = new Thread(runnable, "chat-summary-pub");
            thread.setDaemon(true);
            return thread;
        }));
    }

    ChatSummaryPublisher(GroupAccessService groupAccessService,
                         SimpMessagingTemplate messagingTemplate,
                         ExecutorService executor) {
        this.groupAccessService = groupAccessService;
        this.messagingTemplate = messagingTemplate;
        this.executor = executor;
    }

    public void publishGroupMessageAsync(UUID groupId, AuthenticatedUser actor, MessageResponse message) {
        if (messagingTemplate == null || groupId == null || actor == null || message == null) {
            return;
        }
        String token = actor.accessToken();
        UUID senderId = message.senderId();
        MessageResponse sanitized = message.withoutMyVote();
        GroupMessageUpdatedEvent event = new GroupMessageUpdatedEvent(
                "GROUP_MESSAGE_UPDATED", groupId, sanitized, senderId);
        executor.submit(() -> {
            try {
                Map<String, String> members = groupAccessService.loadMemberNames(groupId, token);
                for (String memberId : members.keySet()) {
                    messagingTemplate.convertAndSendToUser(memberId, SUMMARIES_QUEUE, event);
                }
            } catch (RuntimeException exception) {
                log.warn("Could not publish group summary update for {}: {}", groupId, exception.getMessage());
            }
        });
    }

    public void publishReadUpdated(UUID userId, UUID groupId, long lastReadMessageId) {
        if (messagingTemplate == null || userId == null || groupId == null) {
            return;
        }
        messagingTemplate.convertAndSendToUser(
                userId.toString(),
                SUMMARIES_QUEUE,
                new GroupReadUpdatedEvent("GROUP_READ_UPDATED", groupId, lastReadMessageId));
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdownNow();
    }
}
