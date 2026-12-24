package com.example.chat.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.StreamOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketSession;

import com.example.chat.cache.ChatCacheService;
import com.example.chat.websocket.WebSocketSessionRegistry;

class GroupEventListenerTest {

    @Test
    @SuppressWarnings("unchecked")
    void memberRemovedEvictsCacheClosesActiveSessionAndAcknowledgesEvent() throws Exception {
        UUID groupId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();

        ChatCacheService cache = mock(ChatCacheService.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        StreamOperations<String, Object, Object> streamOps = mock(StreamOperations.class);
        when(redis.opsForStream()).thenReturn(streamOps);

        WebSocketSessionRegistry registry = new WebSocketSessionRegistry();
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn("ws-1");
        when(session.isOpen()).thenReturn(true);
        registry.registerSession(session);
        registry.registerSubscription("ws-1", groupId, userId);

        GroupEventListener listener = new GroupEventListener(cache, registry, redis);
        MapRecord<String, String, String> record = StreamRecords.string(Map.of(
                "type", "MEMBER_REMOVED",
                "groupId", groupId.toString(),
                "userId", userId.toString()))
                .withStreamKey(GroupEventListener.STREAM);

        listener.onMessage(record);

        verify(cache).evictMember(groupId, userId);
        verify(session).close(org.mockito.ArgumentMatchers.argThat(
                status -> status.getCode() == CloseStatus.POLICY_VIOLATION.getCode()));
        verify(streamOps).acknowledge(GroupEventListener.CONSUMER_GROUP, record);
    }

    @Test
    @SuppressWarnings("unchecked")
    void groupDeletedEvictsGroupAndRevokesAllSubscribers() throws Exception {
        UUID groupId = UUID.randomUUID();
        ChatCacheService cache = mock(ChatCacheService.class);
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        StreamOperations<String, Object, Object> streamOps = mock(StreamOperations.class);
        when(redis.opsForStream()).thenReturn(streamOps);

        WebSocketSessionRegistry registry = new WebSocketSessionRegistry();
        WebSocketSession session = mock(WebSocketSession.class);
        when(session.getId()).thenReturn("ws-2");
        when(session.isOpen()).thenReturn(true);
        registry.registerSession(session);
        registry.registerSubscription("ws-2", groupId, UUID.randomUUID());

        GroupEventListener listener = new GroupEventListener(cache, registry, redis);
        MapRecord<String, String, String> record = StreamRecords.string(Map.of(
                "type", "GROUP_DELETED",
                "groupId", groupId.toString()))
                .withStreamKey(GroupEventListener.STREAM);

        listener.onMessage(record);

        verify(cache).evictGroup(groupId);
        verify(session).close(org.mockito.ArgumentMatchers.any(CloseStatus.class));
        assertThat(registry.revokeGroup(groupId)).isZero();
    }
}
