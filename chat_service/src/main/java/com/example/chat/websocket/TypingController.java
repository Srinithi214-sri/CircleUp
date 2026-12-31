package com.example.chat.websocket;

import java.security.Principal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.messaging.handler.annotation.DestinationVariable;
import org.springframework.messaging.handler.annotation.MessageMapping;
import org.springframework.messaging.handler.annotation.Payload;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Controller;

import com.example.chat.membership.GroupAccessService;
import com.example.chat.ratelimit.StompRateLimiter;
import com.example.chat.security.AuthenticatedUser;

/**
 * Ephemeral typing indicator events (never persisted in PostgreSQL).
 * Clients auto-expire typing badges using {@code expiresAt}.
 */
@Controller
public class TypingController {
    private static final Duration TYPING_TTL = Duration.ofSeconds(5);

    private final GroupAccessService groupAccessService;
    private final StompRateLimiter rateLimiter;
    private final SimpMessagingTemplate messagingTemplate;
    private final Clock clock;

    public record TypingRequest(boolean typing) {
    }

    public record TypingEvent(
            UUID groupId,
            UUID userId,
            String displayName,
            boolean typing,
            Instant expiresAt) {
    }

    @Autowired
    public TypingController(GroupAccessService groupAccessService,
                            @Autowired(required = false) StompRateLimiter rateLimiter,
                            SimpMessagingTemplate messagingTemplate,
                            Clock clock) {
        this.groupAccessService = groupAccessService;
        this.rateLimiter = rateLimiter;
        this.messagingTemplate = messagingTemplate;
        this.clock = clock;
    }

    @MessageMapping("/groups/{groupId}/typing")
    public void typing(@DestinationVariable UUID groupId,
                       @Payload TypingRequest request,
                       Principal principal) {
        if (!(principal instanceof AuthenticatedUser user)) {
            throw new AccessDeniedException("Authentication is required");
        }
        if (rateLimiter != null && !rateLimiter.allowTypingQuietly(user.userId())) {
            return;
        }
        groupAccessService.requireMember(groupId, user);
        String name = user.resolvedDisplayName() != null
                ? user.resolvedDisplayName()
                : user.userId().toString().substring(0, 8);
        Instant now = clock.instant();
        Instant expiresAt = request.typing() ? now.plus(TYPING_TTL) : now;
        messagingTemplate.convertAndSend(
                "/topic/groups/" + groupId + "/typing",
                new TypingEvent(groupId, user.userId(), name, request.typing(), expiresAt));
    }
}
