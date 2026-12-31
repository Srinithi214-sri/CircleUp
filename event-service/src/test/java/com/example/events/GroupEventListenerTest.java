package com.example.events;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.example.service.EventService;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.StreamOperations;
import org.springframework.data.redis.core.StringRedisTemplate;

@ExtendWith(MockitoExtension.class)
class GroupEventListenerTest {
    @Mock EventService eventService;
    @Mock StringRedisTemplate redis;
    @Mock StreamOperations<String, Object, Object> streamOps;

    private GroupEventListener listener;

    @BeforeEach
    void setUp() {
        when(redis.opsForStream()).thenReturn(streamOps);
        listener = new GroupEventListener(eventService, redis);
    }

    @Test
    void deletesGroupEventsAndAcknowledgesOnGroupDeleted() {
        UUID groupId = UUID.randomUUID();
        var record = StreamRecords.newRecord()
                .in(GroupEventListener.STREAM)
                .withId(RecordId.of("1-0"))
                .ofMap(Map.of("type", "GROUP_DELETED", "groupId", groupId.toString()));

        listener.onMessage(record);

        verify(eventService).deleteEventsForDeletedGroup(groupId);
        verify(streamOps).acknowledge(GroupEventListener.CONSUMER_GROUP, record);
    }

    @Test
    void skipsMalformedEventAndStillAcknowledges() {
        var record = StreamRecords.newRecord()
                .in(GroupEventListener.STREAM)
                .withId(RecordId.of("2-0"))
                .ofMap(Map.of("type", "GROUP_DELETED", "groupId", "not-a-uuid"));

        listener.onMessage(record);

        verifyNoInteractions(eventService);
        verify(streamOps).acknowledge(GroupEventListener.CONSUMER_GROUP, record);
    }
}
