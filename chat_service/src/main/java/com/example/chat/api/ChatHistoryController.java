package com.example.chat.api;

import java.util.List;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.example.chat.message.ActivityMessageRequest;
import com.example.chat.message.ChatMessageService;
import com.example.chat.message.ChatSummaryRequest;
import com.example.chat.message.ChatSummaryResponse;
import com.example.chat.message.MessagePageResponse;
import com.example.chat.message.MessageResponse;
import com.example.chat.security.CurrentUserProvider;

import jakarta.validation.Valid;

@RestController
public class ChatHistoryController {
    private final ChatMessageService messageService;
    private final CurrentUserProvider currentUserProvider;
    private final SimpMessagingTemplate messagingTemplate;

    public ChatHistoryController(ChatMessageService messageService, CurrentUserProvider currentUserProvider) {
        this(messageService, currentUserProvider, null);
    }

    @Autowired
    public ChatHistoryController(ChatMessageService messageService,
                                 CurrentUserProvider currentUserProvider,
                                 @Autowired(required = false) SimpMessagingTemplate messagingTemplate) {
        this.messageService = messageService;
        this.currentUserProvider = currentUserProvider;
        this.messagingTemplate = messagingTemplate;
    }

    /**
     * Cursor-paginated chat history ordered oldest-first by monotonic sequence ID.
     * - No cursor: latest {@code limit} messages.
     * - {@code afterId}: missed messages newer than {@code afterId} (for reconnect sync).
     * - {@code beforeId}: older messages before {@code beforeId} (for scrolling up).
     */
    @GetMapping("/groups/{groupId}/messages")
    public MessagePageResponse history(@PathVariable UUID groupId,
                                       @RequestParam(required = false) Long afterId,
                                       @RequestParam(required = false) Long beforeId,
                                       @RequestParam(required = false) Integer limit) {
        return messageService.history(groupId, afterId, beforeId, limit, currentUserProvider.currentUser());
    }

    /**
     * Publishes a structured group activity message (expense, settlement, or event) idempotently
     * after the owning microservice saves the record, and broadcasts it to connected members.
     */
    @PostMapping("/groups/{groupId}/activity")
    public ResponseEntity<MessageResponse> postActivity(@PathVariable UUID groupId,
                                                        @Valid @RequestBody ActivityMessageRequest request) {
        ChatMessageService.ActivityResult result =
                messageService.recordActivity(groupId, request, currentUserProvider.currentUser());
        if (result.created() && messagingTemplate != null) {
            messagingTemplate.convertAndSend("/topic/groups/" + groupId, result.message());
        }
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(result.message());
    }

    /** Returns the latest message preview for each group the caller is a member of. */
    @PostMapping("/chat/summaries")
    public List<ChatSummaryResponse> summaries(@Valid @RequestBody ChatSummaryRequest request) {
        return messageService.summaries(request.groupIds(), currentUserProvider.currentUser());
    }
}
