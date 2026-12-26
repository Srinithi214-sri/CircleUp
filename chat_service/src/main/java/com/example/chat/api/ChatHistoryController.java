package com.example.chat.api;

import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.example.chat.message.ChatMessageService;
import com.example.chat.message.MessagePageResponse;
import com.example.chat.security.CurrentUserProvider;

@RestController
public class ChatHistoryController {
    private final ChatMessageService messageService;
    private final CurrentUserProvider currentUserProvider;

    public ChatHistoryController(ChatMessageService messageService, CurrentUserProvider currentUserProvider) {
        this.messageService = messageService;
        this.currentUserProvider = currentUserProvider;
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
}
