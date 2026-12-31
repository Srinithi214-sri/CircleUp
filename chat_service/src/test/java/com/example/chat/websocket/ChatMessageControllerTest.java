package com.example.chat.websocket;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import com.example.chat.exception.ChatException;
import com.example.chat.message.ChatMessageService;
import com.example.chat.message.MessageRequest;
import com.example.chat.message.MessageResponse;
import com.example.chat.message.MessageType;
import com.example.chat.notification.ChatNotificationService;
import com.example.chat.notification.ChatSummaryPublisher;
import com.example.chat.poll.EventPollService;
import com.example.chat.poll.PollVoteRequest;
import com.example.chat.ratelimit.StompRateLimiter;
import com.example.chat.security.AuthenticatedUser;

@ExtendWith(MockitoExtension.class)
class ChatMessageControllerTest {
    @Mock private ChatMessageService messageService;
    @Mock private EventPollService pollService;
    @Mock private ChatNotificationService chatNotificationService;
    @Mock private ChatSummaryPublisher summaryPublisher;
    @Mock private StompRateLimiter rateLimiter;
    @Mock private SimpMessagingTemplate messagingTemplate;

    @Test
    void broadcastsPersistedMessageAndDispatchesNotifications() {
        UUID groupId = UUID.randomUUID();
        UUID senderId = UUID.randomUUID();
        AuthenticatedUser user = new AuthenticatedUser(senderId, "Alice", "token");
        MessageResponse persisted = new MessageResponse(1L, groupId, senderId, "Alice",
                MessageType.TEXT, "hello", Instant.parse("2026-12-23T10:00:00Z"), null);
        when(messageService.send(groupId, new MessageRequest("hello"), user)).thenReturn(persisted);

        new ChatMessageController(messageService, pollService, chatNotificationService, messagingTemplate)
                .send(groupId, new MessageRequest("hello"), user);

        verify(messagingTemplate).convertAndSend("/topic/groups/" + groupId, persisted);
        verify(chatNotificationService).notifyOfflineMembersAsync(groupId, user, persisted);
    }

    @Test
    void delegatesStompVoteToEventPollService() {
        UUID groupId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        AuthenticatedUser voter = new AuthenticatedUser(UUID.randomUUID(), "Bob", "token");

        new ChatMessageController(messageService, pollService, chatNotificationService, messagingTemplate)
                .vote(groupId, eventId, new PollVoteRequest("YES"), voter);

        verify(pollService).vote(groupId, eventId, "YES", voter);
    }

    @Test
    void rateLimitedSendDoesNotPersistOrBroadcast() {
        UUID groupId = UUID.randomUUID();
        UUID senderId = UUID.randomUUID();
        AuthenticatedUser user = new AuthenticatedUser(senderId, "Alice", "token");
        doThrow(new ChatException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Too fast"))
                .when(rateLimiter).checkSendAllowed(senderId);

        assertThatThrownBy(() -> new ChatMessageController(
                messageService, pollService, chatNotificationService, summaryPublisher, rateLimiter, messagingTemplate, false)
                .send(groupId, new MessageRequest("spam"), user))
                .isInstanceOf(ChatException.class)
                .hasMessageContaining("Too fast");

        verifyNoInteractions(messageService, messagingTemplate, chatNotificationService, summaryPublisher);
    }

    @Test
    void defaultSendPublishesSidebarSummaryAndSkipsGeneralChatNotification() {
        UUID groupId = UUID.randomUUID();
        UUID senderId = UUID.randomUUID();
        AuthenticatedUser user = new AuthenticatedUser(senderId, "Alice", "token");
        MessageResponse persisted = new MessageResponse(1L, groupId, senderId, "Alice",
                MessageType.TEXT, "hello", Instant.parse("2026-12-23T10:00:00Z"), null);
        when(messageService.send(groupId, new MessageRequest("hello"), user)).thenReturn(persisted);

        new ChatMessageController(
                messageService, pollService, chatNotificationService, summaryPublisher, rateLimiter, messagingTemplate, false)
                .send(groupId, new MessageRequest("hello"), user);

        verify(messagingTemplate).convertAndSend("/topic/groups/" + groupId, persisted);
        verify(summaryPublisher).publishGroupMessageAsync(groupId, user, persisted);
        verifyNoInteractions(chatNotificationService);
    }
}
