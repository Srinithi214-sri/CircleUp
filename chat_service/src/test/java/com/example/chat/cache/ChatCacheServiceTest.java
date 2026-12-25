package com.example.chat.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import com.example.chat.message.MessageResponse;
import com.example.chat.message.MessageType;
import com.example.chat.message.PollCountsResponse;
import com.example.chat.message.PollDetailsResponse;

class ChatCacheServiceTest {

    @Test
    @SuppressWarnings("unchecked")
    void stripsMyVoteBeforeCachingRecentMessagesAndSetsExpiry() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);

        ChatCacheService cache = new ChatCacheService(redis, true,
                Duration.ofMinutes(5), Duration.ofMinutes(5), Duration.ofMinutes(15),
                Duration.ofMinutes(5), 50, Duration.ofMinutes(10), Duration.ofMinutes(1));

        UUID groupId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        PollDetailsResponse poll = new PollDetailsResponse(
                eventId, "Trip", null, "Beach", "2026-12-30T10:00:00", "2026-12-30T18:00:00",
                "SCHEDULED", new PollCountsResponse(1, 0, 0, 1), "YES");
        MessageResponse msg = new MessageResponse(1L, groupId, UUID.randomUUID(), "Alice",
                MessageType.EVENT_POLL, "Trip", Instant.parse("2026-12-23T10:00:00Z"), poll);

        cache.putRecentMessages(groupId, List.of(msg));

        ArgumentCaptor<String> jsonCaptor = ArgumentCaptor.forClass(String.class);
        verify(valueOps).set(eq(ChatCacheService.recentMessagesKey(groupId)), jsonCaptor.capture(),
                eq(Duration.ofMinutes(5)));
        assertThat(jsonCaptor.getValue()).contains("\"myVote\":null");
        assertThat(jsonCaptor.getValue()).doesNotContain("\"myVote\":\"YES\"");
    }

    @Test
    @SuppressWarnings("unchecked")
    void evictMemberDeletesMembershipAndGroupMembersKeys() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        SetOperations<String, String> setOps = mock(SetOperations.class);
        when(redis.opsForSet()).thenReturn(setOps);

        ChatCacheService cache = new ChatCacheService(redis, true,
                Duration.ofMinutes(5), Duration.ofMinutes(5), Duration.ofMinutes(15),
                Duration.ofMinutes(5), 50, Duration.ofMinutes(10), Duration.ofMinutes(1));

        UUID groupId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();

        cache.evictMember(groupId, userId);

        verify(redis).delete(ChatCacheService.membershipKey(groupId, userId));
        verify(redis).delete(ChatCacheService.membersKey(groupId));
        verify(setOps).remove(ChatCacheService.groupCachedUsersKey(groupId), userId.toString());
    }

    @Test
    @SuppressWarnings("unchecked")
    void returnsEmptyOptionalWhenValkeyThrows() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(any())).thenThrow(new RuntimeException("connection refused"));

        ChatCacheService cache = new ChatCacheService(redis, true,
                Duration.ofMinutes(5), Duration.ofMinutes(5), Duration.ofMinutes(15),
                Duration.ofMinutes(5), 50, Duration.ofMinutes(10), Duration.ofMinutes(1));

        assertThat(cache.getMembership(UUID.randomUUID(), UUID.randomUUID())).isEmpty();
        assertThat(cache.getRecentMessages(UUID.randomUUID())).isEmpty();
        assertThat(cache.getPollCounts(UUID.randomUUID())).isEmpty();
    }
}
