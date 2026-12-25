package com.example.chat.message;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.HttpStatus;

import com.example.chat.cache.ChatCacheService;
import com.example.chat.exception.ChatException;
import com.example.chat.membership.GroupAccessService;
import com.example.chat.membership.GroupMembershipClient;
import com.example.chat.poll.EventPollService;
import com.example.chat.security.AuthenticatedUser;

@ExtendWith(MockitoExtension.class)
class ChatMessageServiceTest {
    private static final UUID GROUP_ID = UUID.randomUUID();
    private static final UUID USER_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-23T10:00:00Z");

    @Mock private ChatMessageRepository repository;
    @Mock private GroupMembershipClient membershipClient;
    @Mock private EventPollService pollService;
    @Mock private StringRedisTemplate redis;
    @Mock private ValueOperations<String, String> valueOps;
    @Mock private org.springframework.data.redis.core.SetOperations<String, String> setOps;

    private ChatCacheService cache;
    private ChatMessageService service;
    private AuthenticatedUser user;

    @BeforeEach
    void setUp() {
        lenient().when(redis.opsForValue()).thenReturn(valueOps);
        lenient().when(redis.opsForSet()).thenReturn(setOps);
        cache = new ChatCacheService(redis, true,
                Duration.ofMinutes(5), Duration.ofMinutes(5), Duration.ofMinutes(15),
                Duration.ofMinutes(5), 50, Duration.ofMinutes(10), Duration.ofMinutes(1));
        service = new ChatMessageService(repository, new GroupAccessService(membershipClient, cache),
                cache, pollService, Clock.fixed(NOW, ZoneOffset.UTC), 20, 50, 100);
        user = new AuthenticatedUser(USER_ID, "Alice", "verified-jwt");
    }

    @Test
    void authorizedMemberMessageUsesPrincipalPersistsWithUsernameAndReturnsFields() {
        when(membershipClient.isMember(GROUP_ID, USER_ID, "verified-jwt")).thenReturn(true);
        when(repository.save(any(ChatMessage.class))).thenAnswer(invocation -> {
            ChatMessage msg = invocation.getArgument(0);
            setId(msg, 42L);
            return msg;
        });

        MessageResponse response = service.send(GROUP_ID, "Hello everyone!", user);

        assertThat(response.id()).isEqualTo(42L);
        assertThat(response.groupId()).isEqualTo(GROUP_ID);
        assertThat(response.senderId()).isEqualTo(USER_ID);
        assertThat(response.senderUsername()).isEqualTo("Alice");
        assertThat(response.messageType()).isEqualTo(MessageType.TEXT);
        assertThat(response.content()).isEqualTo("Hello everyone!");
        assertThat(response.createdAt()).isEqualTo(NOW);
        verify(repository).save(any(ChatMessage.class));
    }

    @Test
    void nonMemberCannotSendAndMessageIsNotPersisted() {
        when(membershipClient.isMember(GROUP_ID, USER_ID, "verified-jwt")).thenReturn(false);

        assertThatThrownBy(() -> service.send(GROUP_ID, "private message", user))
                .isInstanceOf(ChatException.class)
                .satisfies(exception -> assertThat(((ChatException) exception).status())
                        .isEqualTo(HttpStatus.FORBIDDEN));
        verify(repository, never()).save(any());
    }

    @Test
    void afterIdCursorReturnsMissedMessagesOldestFirstWithPollHydration() {
        UUID eventId = UUID.randomUUID();
        ChatMessage m2 = withId(new ChatMessage(GROUP_ID, USER_ID, "Bob", "second", NOW), 2L);
        ChatMessage m3 = withId(new ChatMessage(GROUP_ID, USER_ID, "Alice",
                MessageType.EVENT_POLL, "Trip", eventId, NOW.plusSeconds(1)), 3L);
        PollDetailsResponse hydrated = new PollDetailsResponse(
                eventId, "Trip", null, "Beach", "2026-12-30T10:00:00", "2026-12-30T18:00:00",
                "SCHEDULED", new PollCountsResponse(2, 1, 0, 3), "YES");

        when(membershipClient.isMember(GROUP_ID, USER_ID, "verified-jwt")).thenReturn(true);
        when(repository.findByGroupIdAndIdGreaterThanOrderByIdAsc(GROUP_ID, 1L, PageRequest.of(0, 3)))
                .thenReturn(List.of(m2, m3));
        when(repository.findAllById(List.of(3L))).thenReturn(List.of(m3));
        when(pollService.hydratePolls(any(), eq(user))).thenReturn(Map.of(eventId, hydrated));

        MessagePageResponse page = service.history(GROUP_ID, 1L, null, 2, user);

        assertThat(page.messages()).extracting(MessageResponse::id).containsExactly(2L, 3L);
        assertThat(page.oldestId()).isEqualTo(2L);
        assertThat(page.newestId()).isEqualTo(3L);
        assertThat(page.hasMore()).isFalse();
        assertThat(page.messages().get(1).poll()).isEqualTo(hydrated);
        assertThat(page.messages().get(1).poll().myVote()).isEqualTo("YES");
    }

    @Test
    void beforeIdCursorReturnsOlderMessagesOldestFirstAndSetsHasMore() {
        ChatMessage m3 = withId(new ChatMessage(GROUP_ID, USER_ID, "Alice", "three", NOW), 3L);
        ChatMessage m2 = withId(new ChatMessage(GROUP_ID, USER_ID, "Alice", "two", NOW), 2L);
        ChatMessage m1 = withId(new ChatMessage(GROUP_ID, USER_ID, "Alice", "one", NOW), 1L);

        when(membershipClient.isMember(GROUP_ID, USER_ID, "verified-jwt")).thenReturn(true);
        when(repository.findByGroupIdAndIdLessThanOrderByIdDesc(GROUP_ID, 4L, PageRequest.of(0, 3)))
                .thenReturn(List.of(m3, m2, m1));

        MessagePageResponse page = service.history(GROUP_ID, null, 4L, 2, user);

        assertThat(page.messages()).extracting(MessageResponse::id).containsExactly(2L, 3L);
        assertThat(page.hasMore()).isTrue();
    }

    @Test
    void fallsBackToDatabaseAndMembershipServiceWhenValkeyIsDown() {
        when(valueOps.get(any())).thenThrow(new RuntimeException("Valkey connection refused"));
        when(membershipClient.isMember(GROUP_ID, USER_ID, "verified-jwt")).thenReturn(true);
        ChatMessage m1 = withId(new ChatMessage(GROUP_ID, USER_ID, "Alice", "survives", NOW), 1L);
        when(repository.findByGroupIdOrderByIdDesc(GROUP_ID, PageRequest.of(0, 51)))
                .thenReturn(List.of(m1));

        MessagePageResponse page = service.history(GROUP_ID, null, null, 50, user);

        assertThat(page.messages()).extracting(MessageResponse::content).containsExactly("survives");
        verify(membershipClient).isMember(GROUP_ID, USER_ID, "verified-jwt");
    }

    @Test
    void rejectsBothAfterIdAndBeforeIdTogether() {
        assertThatThrownBy(() -> service.history(GROUP_ID, 1L, 5L, 20, user))
                .isInstanceOf(ChatException.class)
                .satisfies(ex -> assertThat(((ChatException) ex).code()).isEqualTo("INVALID_PAGINATION"));
        verifyNoInteractions(repository);
    }

    @Test
    void sendSucceedsWhenValkeyFailsAfterDatabaseSave() {
        when(membershipClient.isMember(GROUP_ID, USER_ID, "verified-jwt")).thenReturn(true);
        when(valueOps.get(any())).thenThrow(new RuntimeException("Valkey connection refused"));
        org.mockito.Mockito.doThrow(new RuntimeException("Valkey write refused"))
                .when(valueOps).set(any(), any(), any(Duration.class));
        when(repository.save(any(ChatMessage.class))).thenAnswer(invocation -> {
            ChatMessage msg = invocation.getArgument(0);
            setId(msg, 99L);
            return msg;
        });

        MessageResponse response = service.send(GROUP_ID, "still saved", user);

        assertThat(response.id()).isEqualTo(99L);
        assertThat(response.content()).isEqualTo("still saved");
        verify(repository).save(any(ChatMessage.class));
    }

    private static ChatMessage withId(ChatMessage message, Long id) {
        setId(message, id);
        return message;
    }

    private static void setId(ChatMessage message, Long id) {
        try {
            Field field = ChatMessage.class.getDeclaredField("id");
            field.setAccessible(true);
            field.set(message, id);
        } catch (ReflectiveOperationException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
