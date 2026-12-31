package com.example.chat.websocket;

import java.security.Principal;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Controller;
import org.springframework.validation.annotation.Validated;

import com.example.chat.message.ChatMessageService;
import com.example.chat.message.MessageRequest;
import com.example.chat.message.MessageResponse;
import com.example.chat.notification.ChatNotificationService;
import com.example.chat.notification.ChatSummaryPublisher;
import com.example.chat.poll.EventPollService;
import com.example.chat.poll.PollVoteRequest;
import com.example.chat.ratelimit.StompRateLimiter;
import com.example.chat.receipt.ReadReceiptService;
import com.example.chat.security.AuthenticatedUser;

import jakarta.validation.Valid;

@Controller
@Validated
public class ChatMessageController {
    private final ChatMessageService messageService;
    private final EventPollService pollService;
    private final ChatNotificationService chatNotificationService;
    private final ChatSummaryPublisher summaryPublisher;
    private final StompRateLimiter rateLimiter;
    private final SimpMessagingTemplate messagingTemplate;
    private final boolean generalChatNotificationsEnabled;

    public ChatMessageController(ChatMessageService messageService, SimpMessagingTemplate messagingTemplate) {
        this(messageService, null, null, null, null, messagingTemplate, false);
    }

    public ChatMessageController(ChatMessageService messageService,
                                 EventPollService pollService,
                                 SimpMessagingTemplate messagingTemplate) {
        this(messageService, pollService, null, null, null, messagingTemplate, false);
    }

    public ChatMessageController(ChatMessageService messageService,
                                 EventPollService pollService,
                                 ChatNotificationService chatNotificationService,
                                 SimpMessagingTemplate messagingTemplate) {
        this(messageService, pollService, chatNotificationService, null, null, messagingTemplate, true);
    }

    public ChatMessageController(ChatMessageService messageService,
                                 EventPollService pollService,
                                 ChatNotificationService chatNotificationService,
                                 StompRateLimiter rateLimiter,
                                 SimpMessagingTemplate messagingTemplate) {
        this(messageService, pollService, chatNotificationService, null, rateLimiter, messagingTemplate, false);
    }

    @Autowired
    public ChatMessageController(ChatMessageService messageService,
                                 @Autowired(required = false) EventPollService pollService,
                                 @Autowired(required = false) ChatNotificationService chatNotificationService,
                                 @Autowired(required = false) ChatSummaryPublisher summaryPublisher,
                                 @Autowired(required = false) StompRateLimiter rateLimiter,
                                 SimpMessagingTemplate messagingTemplate,
                                 @Value("${chat.notifications.enabled:false}") boolean generalChatNotificationsEnabled) {
        this.messageService = messageService;
        this.pollService = pollService;
        this.chatNotificationService = chatNotificationService;
        this.summaryPublisher = summaryPublisher;
        this.rateLimiter = rateLimiter;
        this.messagingTemplate = messagingTemplate;
        this.generalChatNotificationsEnabled = generalChatNotificationsEnabled;
    }

    @MessageMapping("/groups/{groupId}/chat.send")
    public void send(@DestinationVariable UUID groupId,
                     @Valid @Payload MessageRequest request,
                     Principal principal) {
        if (!(principal instanceof AuthenticatedUser sender)) {
            throw new AccessDeniedException("Authentication is required");
        }
        if (rateLimiter != null) {
            rateLimiter.checkSendAllowed(sender.userId());
        }
        MessageResponse persisted = messageService.send(groupId, request, sender);
        messagingTemplate.convertAndSend("/topic/groups/" + groupId, persisted);
        if (request.clientMessageId() != null && !request.clientMessageId().isBlank()) {
            messagingTemplate.convertAndSendToUser(
                    sender.getName(),
                    "/queue/acks",
                    new ReadReceiptService.MessageAckEvent(
                            request.clientMessageId().trim(),
                            persisted.id(),
                            groupId,
                            "SAVED",
                            persisted.createdAt()));
        }
        if (summaryPublisher != null) {
            summaryPublisher.publishGroupMessageAsync(groupId, sender, persisted);
        }
        // Disabled by default: chat unread counts & previews live on each group row, not in general notifications.
        if (generalChatNotificationsEnabled && chatNotificationService != null) {
            chatNotificationService.notifyOfflineMembersAsync(groupId, sender, persisted);
        }
    }

    @MessageMapping("/groups/{groupId}/polls/{eventId}/vote")
    public void vote(@DestinationVariable UUID groupId,
                     @DestinationVariable UUID eventId,
                     @Valid @Payload PollVoteRequest request,
                     Principal principal) {
        if (!(principal instanceof AuthenticatedUser voter)) {
            throw new AccessDeniedException("Authentication is required");
        }
        if (rateLimiter != null) {
            rateLimiter.checkSendAllowed(voter.userId());
        }
        if (pollService == null) {
            throw new IllegalStateException("Poll voting is not configured");
        }
        pollService.vote(groupId, eventId, request.vote(), voter);
    }
}
