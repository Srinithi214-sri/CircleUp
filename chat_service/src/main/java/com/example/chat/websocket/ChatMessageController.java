package com.example.chat.websocket;

import java.security.Principal;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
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
import com.example.chat.poll.EventPollService;
import com.example.chat.poll.PollVoteRequest;
import com.example.chat.security.AuthenticatedUser;

import jakarta.validation.Valid;

@Controller
@Validated
public class ChatMessageController {
    private final ChatMessageService messageService;
    private final EventPollService pollService;
    private final ChatNotificationService chatNotificationService;
    private final SimpMessagingTemplate messagingTemplate;

    public ChatMessageController(ChatMessageService messageService, SimpMessagingTemplate messagingTemplate) {
        this(messageService, null, null, messagingTemplate);
    }

    public ChatMessageController(ChatMessageService messageService,
                                 EventPollService pollService,
                                 SimpMessagingTemplate messagingTemplate) {
        this(messageService, pollService, null, messagingTemplate);
    }

    @Autowired
    public ChatMessageController(ChatMessageService messageService,
                                 @Autowired(required = false) EventPollService pollService,
                                 @Autowired(required = false) ChatNotificationService chatNotificationService,
                                 SimpMessagingTemplate messagingTemplate) {
        this.messageService = messageService;
        this.pollService = pollService;
        this.chatNotificationService = chatNotificationService;
        this.messagingTemplate = messagingTemplate;
    }

    @MessageMapping("/groups/{groupId}/chat.send")
    public void send(@DestinationVariable UUID groupId,
                     @Valid @Payload MessageRequest request,
                     Principal principal) {
        if (!(principal instanceof AuthenticatedUser sender)) {
            throw new AccessDeniedException("Authentication is required");
        }
        MessageResponse persisted = messageService.send(groupId, request.content(), sender);
        messagingTemplate.convertAndSend("/topic/groups/" + groupId, persisted);
        if (chatNotificationService != null) {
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
        if (pollService == null) {
            throw new IllegalStateException("Poll voting is not configured");
        }
        // EventPollService delegates vote storage to event-service, updates Valkey cache,
        // and broadcasts POLL_UPDATED to /topic/groups/{groupId}.
        pollService.vote(groupId, eventId, request.vote(), voter);
    }
}
