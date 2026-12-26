package com.example.chat.notification;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.example.chat.membership.GroupAccessService;
import com.example.chat.message.MessageResponse;
import com.example.chat.security.AuthenticatedUser;
import com.example.chat.websocket.WebSocketSessionRegistry;

import jakarta.annotation.PreDestroy;

/**
 * Determines which group members are not actively viewing this group chat (either offline or
 * viewing another group) and asks notification-service to persist and push unread notifications.
 * Runs asynchronously so notification latency or failure never affects saved chat messages.
 */
@Service
public class ChatNotificationService {
    private static final Logger log = LoggerFactory.getLogger(ChatNotificationService.class);
    private static final int MAX_PREVIEW_LENGTH = 140;

    private final GroupAccessService groupAccessService;
    private final WebSocketSessionRegistry sessionRegistry;
    private final ChatNotificationClient notificationClient;
    private final ExecutorService executor;

    @Autowired
    public ChatNotificationService(GroupAccessService groupAccessService,
                                   WebSocketSessionRegistry sessionRegistry,
                                   @Autowired(required = false) ChatNotificationClient notificationClient) {
        this(groupAccessService, sessionRegistry, notificationClient, Executors.newFixedThreadPool(2, runnable -> {
            Thread thread = new Thread(runnable, "chat-notifier");
            thread.setDaemon(true);
            return thread;
        }));
    }

    ChatNotificationService(GroupAccessService groupAccessService,
                            WebSocketSessionRegistry sessionRegistry,
                            ChatNotificationClient notificationClient,
                            ExecutorService executor) {
        this.groupAccessService = groupAccessService;
        this.sessionRegistry = sessionRegistry;
        this.notificationClient = notificationClient;
        this.executor = executor;
    }

    public void notifyOfflineMembersAsync(UUID groupId, AuthenticatedUser sender, MessageResponse message) {
        if (notificationClient == null || groupId == null || sender == null || message == null) {
            return;
        }
        Set<UUID> activeViewers = sessionRegistry == null
                ? Set.of()
                : sessionRegistry.activeUserIdsInGroup(groupId);
        // Capture current active viewers before handing off so switching right after send stays consistent.
        executor.submit(() -> {
            try {
                dispatch(groupId, sender, message, activeViewers);
            } catch (RuntimeException exception) {
                log.warn("Chat notification dispatch failed for group {}: {}", groupId, exception.getMessage());
            }
        });
    }

    /** Computes recipients = group members - sender - users actively subscribed to this group topic. */
    Set<UUID> dispatch(UUID groupId, AuthenticatedUser sender, MessageResponse message, Set<UUID> activeViewers) {
        Map<String, String> members = groupAccessService.loadMemberNames(groupId, sender.accessToken());
        if (members.isEmpty()) {
            return Set.of();
        }
        Set<UUID> recipients = new LinkedHashSet<>();
        for (String memberIdText : members.keySet()) {
            UUID memberId;
            try {
                memberId = UUID.fromString(memberIdText);
            } catch (IllegalArgumentException ignored) {
                continue;
            }
            if (!memberId.equals(sender.userId()) && !activeViewers.contains(memberId)) {
                recipients.add(memberId);
            }
        }
        if (recipients.isEmpty()) {
            return Set.of();
        }
        notificationClient.notifyChatMessage(
                groupId,
                message.senderUsername(),
                truncatePreview(message.content()),
                recipients,
                sender.accessToken());
        return recipients;
    }

    static String truncatePreview(String content) {
        if (content == null) {
            return "";
        }
        String collapsed = content.strip().replaceAll("\\s+", " ");
        if (collapsed.length() <= MAX_PREVIEW_LENGTH) {
            return collapsed;
        }
        return collapsed.substring(0, MAX_PREVIEW_LENGTH - 1) + "…";
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdownNow();
    }
}
