package com.example.chat.poll;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.HttpStatus;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import com.example.chat.cache.ChatCacheService;
import com.example.chat.exception.ChatException;
import com.example.chat.membership.GroupAccessService;
import com.example.chat.membership.GroupMembershipClient;
import com.example.chat.message.ChatMessage;
import com.example.chat.message.ChatMessageRepository;
import com.example.chat.message.MessageResponse;
import com.example.chat.message.PollCountsResponse;
import com.example.chat.message.PollDetailsResponse;
import com.example.chat.security.AuthenticatedUser;

@ExtendWith(MockitoExtension.class)
class EventPollServiceTest {
    private static final UUID GROUP_ID = UUID.randomUUID();
    private static final UUID EVENT_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-23T12:00:00Z");

    @Mock private EventPollRepository pollRepository;
    @Mock private ChatMessageRepository messageRepository;
    @Mock private EventPollClient eventPollClient;
    @Mock private GroupMembershipClient membershipClient;
    @Mock private SimpMessagingTemplate messagingTemplate;
    @Mock private StringRedisTemplate redis;
    @Mock private ValueOperations<String, String> valueOps;

    private EventPollService service;
    private AuthenticatedUser user;

    @BeforeEach
    void setUp() {
        lenient().when(redis.opsForValue()).thenReturn(valueOps);
        ChatCacheService cache = new ChatCacheService(redis, true,
                Duration.ofMinutes(5), Duration.ofMinutes(5), Duration.ofMinutes(15),
                Duration.ofMinutes(5), 50, Duration.ofMinutes(10), Duration.ofMinutes(1));
        service = new EventPollService(pollRepository, messageRepository, eventPollClient,
                new GroupAccessService(membershipClient, cache), cache, messagingTemplate,
                Clock.fixed(NOW, ZoneOffset.UTC));
        user = new AuthenticatedUser(USER_ID, "Alice", "jwt-token");
    }

    @Test
    void createEventPollIsIdempotentOnRetry() {
        EventPoll existing = new EventPoll(EVENT_ID, GROUP_ID, 77L, "Dinner", null,
                "Cafe", "2026-12-30T19:00:00", "2026-12-30T21:00:00", "SCHEDULED", NOW);
        when(pollRepository.findById(EVENT_ID)).thenReturn(Optional.of(existing));

        EventPollService.CreatePollResult result = service.createEventPoll(command());

        assertThat(result.messageId()).isEqualTo(77L);
        assertThat(result.alreadyExisted()).isTrue();
        verify(messageRepository, never()).saveAndFlush(any());
        verify(messagingTemplate, never()).convertAndSend(any(String.class), any(Object.class));
    }

    @Test
    void createEventPollPersistsAndBroadcastsOnceAndHandlesConcurrentDuplicate() {
        when(pollRepository.findById(EVENT_ID))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(new EventPoll(EVENT_ID, GROUP_ID, 99L, "Dinner", null,
                        "Cafe", "2026-12-30T19:00:00", "2026-12-30T21:00:00", "SCHEDULED", NOW)));
        when(messageRepository.saveAndFlush(any(ChatMessage.class)))
                .thenThrow(new DataIntegrityViolationException("duplicate event_id"));

        EventPollService.CreatePollResult result = service.createEventPoll(command());

        assertThat(result.messageId()).isEqualTo(99L);
        assertThat(result.alreadyExisted()).isTrue();
    }

    @Test
    void createEventPollSavesMessageThenBroadcastsToGroup() {
        when(pollRepository.findById(EVENT_ID)).thenReturn(Optional.empty());
        when(messageRepository.saveAndFlush(any(ChatMessage.class))).thenAnswer(inv -> {
            ChatMessage msg = inv.getArgument(0);
            Field field = ChatMessage.class.getDeclaredField("id");
            field.setAccessible(true);
            field.set(msg, 12L);
            return msg;
        });
        when(pollRepository.saveAndFlush(any(EventPoll.class))).thenAnswer(inv -> inv.getArgument(0));

        EventPollService.CreatePollResult result = service.createEventPoll(command());

        assertThat(result.messageId()).isEqualTo(12L);
        assertThat(result.alreadyExisted()).isFalse();
        ArgumentCaptor<MessageResponse> captor = ArgumentCaptor.forClass(MessageResponse.class);
        verify(messagingTemplate).convertAndSend(eq("/topic/groups/" + GROUP_ID), captor.capture());
        assertThat(captor.getValue().poll().counts().yes()).isEqualTo(1L);
    }

    @Test
    void votingCallsEventServiceUpdatesCountsAndBroadcastsToGroupEvenIfValkeyFails() {
        when(valueOps.get(any())).thenThrow(new RuntimeException("Valkey down"));
        when(membershipClient.isMember(GROUP_ID, USER_ID, "jwt-token")).thenReturn(true);
        EventPoll poll = new EventPoll(EVENT_ID, GROUP_ID, 12L, "Dinner", null,
                "Cafe", "2026-12-30T19:00:00", "2026-12-30T21:00:00", "SCHEDULED", NOW);
        when(pollRepository.findById(EVENT_ID)).thenReturn(Optional.of(poll));
        when(eventPollClient.submitVote(EVENT_ID, "MAYBE", "jwt-token"))
                .thenReturn(new PollSummaryData(EVENT_ID, GROUP_ID, "Dinner", "Cafe",
                        "2026-12-30T19:00:00", "2026-12-30T21:00:00", "SCHEDULED",
                        new PollCountsResponse(1, 0, 1, 2), "MAYBE"));

        PollDetailsResponse response = service.vote(GROUP_ID, EVENT_ID, "maybe", user);

        assertThat(response.myVote()).isEqualTo("MAYBE");
        assertThat(response.counts().total()).isEqualTo(2L);
        verify(eventPollClient).submitVote(EVENT_ID, "MAYBE", "jwt-token");
        ArgumentCaptor<PollBroadcastEvent> captor = ArgumentCaptor.forClass(PollBroadcastEvent.class);
        verify(messagingTemplate).convertAndSend(eq("/topic/groups/" + GROUP_ID), captor.capture());
        assertThat(captor.getValue().type()).isEqualTo("POLL_UPDATED");
        assertThat(captor.getValue().counts().maybe()).isEqualTo(1L);
    }

    @Test
    void nonMemberCannotVoteAndInvalidVoteIsRejected() {
        assertThatThrownBy(() -> service.vote(GROUP_ID, EVENT_ID, "INVALID", user))
                .isInstanceOf(ChatException.class)
                .satisfies(ex -> assertThat(((ChatException) ex).status()).isEqualTo(HttpStatus.BAD_REQUEST));

        when(membershipClient.isMember(GROUP_ID, USER_ID, "jwt-token")).thenReturn(false);
        assertThatThrownBy(() -> service.vote(GROUP_ID, EVENT_ID, "YES", user))
                .isInstanceOf(ChatException.class)
                .satisfies(ex -> assertThat(((ChatException) ex).status()).isEqualTo(HttpStatus.FORBIDDEN));
        verify(eventPollClient, never()).submitVote(any(), any(), any());
    }

    @Test
    void externalVoteNotificationBroadcastsUpdatedCounts() {
        EventPoll poll = new EventPoll(EVENT_ID, GROUP_ID, 15L, "Dinner", null,
                "Cafe", "2026-12-30T19:00:00", "2026-12-30T21:00:00", "SCHEDULED", NOW);
        when(pollRepository.findById(EVENT_ID)).thenReturn(Optional.of(poll));

        boolean broadcasted = service.notifyPollUpdated(new EventPollService.NotifyPollUpdatedCommand(
                EVENT_ID, GROUP_ID, "SCHEDULED", new PollCountsResponse(3, 1, 0, 4),
                null, null, null, null));

        assertThat(broadcasted).isTrue();
        verify(messagingTemplate).convertAndSend(eq("/topic/groups/" + GROUP_ID), any(PollBroadcastEvent.class));
    }

    @Test
    void externalVoteNotificationBroadcastsForFallbackEventActivityMessage() {
        when(pollRepository.findById(EVENT_ID)).thenReturn(Optional.empty());
        ChatMessage fallback = new ChatMessage(
                GROUP_ID, USER_ID, "Alice",
                com.example.chat.message.MessageType.EVENT_ACTIVITY, "Cricket",
                EVENT_ID, EVENT_ID, null, NOW);
        when(messageRepository.findByEventId(EVENT_ID)).thenReturn(Optional.of(fallback));

        boolean broadcasted = service.notifyPollUpdated(new EventPollService.NotifyPollUpdatedCommand(
                EVENT_ID, GROUP_ID, "SCHEDULED", new PollCountsResponse(2, 1, 1, 4),
                "Cricket", "College Ground", "2026-12-28T10:00:00Z", "2026-12-28T12:00:00Z"));

        assertThat(broadcasted).isTrue();
        ArgumentCaptor<PollBroadcastEvent> captor = ArgumentCaptor.forClass(PollBroadcastEvent.class);
        verify(messagingTemplate).convertAndSend(eq("/topic/groups/" + GROUP_ID), captor.capture());
        assertThat(captor.getValue().counts().yes()).isEqualTo(2L);
        assertThat(captor.getValue().counts().total()).isEqualTo(4L);
    }

    private static EventPollService.CreatePollCommand command() {
        return new EventPollService.CreatePollCommand(
                EVENT_ID, GROUP_ID, USER_ID, "Alice", "Dinner", "Team dinner",
                "Cafe", "2026-12-30T19:00:00", "2026-12-30T21:00:00", "SCHEDULED",
                new PollCountsResponse(1, 0, 0, 1));
    }
}
