package com.example.chat.api;

import java.util.List;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.example.chat.message.ActivityMessageRequest;
import com.example.chat.message.ChatMessageEvent;
import com.example.chat.message.ChatMessageService;
import com.example.chat.message.ChatSummaryRequest;
import com.example.chat.message.ChatSummaryResponse;
import com.example.chat.message.MessagePageResponse;
import com.example.chat.message.MessageResponse;
import com.example.chat.notification.ChatSummaryPublisher;
import com.example.chat.security.AuthenticatedUser;
import com.example.chat.security.CurrentUserProvider;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

@RestController
public class ChatHistoryController {
    private final ChatMessageService messageService;
    private final CurrentUserProvider currentUserProvider;
    private final SimpMessagingTemplate messagingTemplate;
    private final ChatSummaryPublisher summaryPublisher;

    public record EditMessageRequest(
            @NotBlank(message = "Message content must not be empty")
            @Size(max = 5000, message = "Message content is too long")
            String content) {
    }

    public ChatHistoryController(ChatMessageService messageService, CurrentUserProvider currentUserProvider) {
        this(messageService, currentUserProvider, null, null);
    }

    public ChatHistoryController(ChatMessageService messageService,
                                 CurrentUserProvider currentUserProvider,
                                 SimpMessagingTemplate messagingTemplate) {
        this(messageService, currentUserProvider, messagingTemplate, null);
    }

    @Autowired
    public ChatHistoryController(ChatMessageService messageService,
                                 CurrentUserProvider currentUserProvider,
                                 @Autowired(required = false) SimpMessagingTemplate messagingTemplate,
                                 @Autowired(required = false) ChatSummaryPublisher summaryPublisher) {
        this.messageService = messageService;
        this.currentUserProvider = currentUserProvider;
        this.messagingTemplate = messagingTemplate;
        this.summaryPublisher = summaryPublisher;
    }

    @GetMapping("/groups/{groupId}/messages")
    public MessagePageResponse history(@PathVariable UUID groupId,
                                       @RequestParam(required = false) Long afterId,
                                       @RequestParam(required = false) Long beforeId,
                                       @RequestParam(required = false) Integer limit) {
        return messageService.history(groupId, afterId, beforeId, limit, currentUserProvider.currentUser());
    }

    @PatchMapping("/groups/{groupId}/messages/{messageId}")
    public MessageResponse edit(@PathVariable UUID groupId,
                                @PathVariable Long messageId,
                                @Valid @RequestBody EditMessageRequest request) {
        AuthenticatedUser user = currentUserProvider.currentUser();
        MessageResponse updated = messageService.editMessage(groupId, messageId, request.content(), user);
        if (messagingTemplate != null) {
            messagingTemplate.convertAndSend("/topic/groups/" + groupId, ChatMessageEvent.edited(updated));
        }
        if (summaryPublisher != null) {
            summaryPublisher.publishGroupMessageAsync(groupId, user, updated);
        }
        return updated;
    }

    @DeleteMapping("/groups/{groupId}/messages/{messageId}")
    public MessageResponse delete(@PathVariable UUID groupId,
                                  @PathVariable Long messageId) {
        AuthenticatedUser user = currentUserProvider.currentUser();
        MessageResponse tombstone = messageService.deleteMessage(groupId, messageId, user);
        if (messagingTemplate != null) {
            messagingTemplate.convertAndSend("/topic/groups/" + groupId, ChatMessageEvent.deleted(tombstone));
        }
        if (summaryPublisher != null) {
            summaryPublisher.publishGroupMessageAsync(groupId, user, tombstone);
        }
        return tombstone;
    }

    @PostMapping("/groups/{groupId}/activity")
    public ResponseEntity<MessageResponse> postActivity(@PathVariable UUID groupId,
                                                        @Valid @RequestBody ActivityMessageRequest request) {
        AuthenticatedUser user = currentUserProvider.currentUser();
        ChatMessageService.ActivityResult result = messageService.recordActivity(groupId, request, user);
        if (result.created() && messagingTemplate != null) {
            messagingTemplate.convertAndSend("/topic/groups/" + groupId, result.message());
        }
        if (result.created() && summaryPublisher != null) {
            summaryPublisher.publishGroupMessageAsync(groupId, user, result.message());
        }
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(result.message());
    }

    @PostMapping("/chat/summaries")
    public List<ChatSummaryResponse> summaries(@Valid @RequestBody ChatSummaryRequest request) {
        return messageService.summaries(request.groupIds(), currentUserProvider.currentUser());
    }

    @GetMapping("/chat/search")
    public List<MessageResponse> search(@RequestParam("q") String query,
                                        @RequestParam("groupIds") List<UUID> groupIds,
                                        @RequestParam(required = false) Integer limit,
                                        @RequestParam(required = false) Integer offset) {
        return messageService.search(query, groupIds, limit, offset, currentUserProvider.currentUser());
    }
}
