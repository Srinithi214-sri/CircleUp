package com.circleup.location_service.realtime;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.StreamOperations;
import org.springframework.data.redis.core.StringRedisTemplate;

import com.circleup.location_service.service.LiveLocationService;
import com.circleup.location_service.service.LocationPinService;

// group-service's MEMBER_REMOVED events, with the services and Valkey mocked
@ExtendWith(MockitoExtension.class)
class GroupEventListenerTest {

    private static final UUID GROUP = UUID.randomUUID();
    private static final UUID USER = UUID.randomUUID();
    private static final long EVENT_MILLIS = 1_700_000_000_123L;

    @Mock
    private LiveLocationService liveLocationService;

    @Mock
    private LocationPinService locationPinService;

    @Mock
    private StringRedisTemplate redis;

    @Mock
    private StreamOperations<String, Object, Object> streams;

    private GroupEventListener listener;

    @BeforeEach
    void setUp() {
        when(redis.opsForStream()).thenReturn(streams);
        listener = new GroupEventListener(liveLocationService, locationPinService, redis);
    }

    @Test
    void memberRemovedEndsSharingAndDeletesPinsAsOfTheEventsTime() {
        MapRecord<String, String, String> event =
                record(Map.of("type", "MEMBER_REMOVED", "groupId", GROUP.toString(), "userId", USER.toString()));

        listener.onMessage(event);

        Instant removedAt = Instant.ofEpochMilli(EVENT_MILLIS);
        verify(liveLocationService).endSharingOfRemovedMember(GROUP, USER, removedAt);
        verify(locationPinService).removePinsOfRemovedMember(GROUP, USER, removedAt);
        verify(streams).acknowledge(GroupEventListener.CONSUMER_GROUP, event);
    }

    @Test
    void otherEventTypesAreAcknowledgedAndIgnored() {
        MapRecord<String, String, String> event = record(Map.of("type", "GROUP_DELETED", "groupId", GROUP.toString()));

        listener.onMessage(event);

        verifyNoInteractions(liveLocationService, locationPinService);
        verify(streams).acknowledge(GroupEventListener.CONSUMER_GROUP, event);
    }

    @Test
    void unreadableEventsAreAcknowledgedSoTheyAreNotRetriedForever() {
        MapRecord<String, String, String> event = record(Map.of("type", "MEMBER_REMOVED", "groupId", "not-a-uuid"));

        listener.onMessage(event);

        verify(liveLocationService, never()).endSharingOfRemovedMember(any(), any(), any());
        verify(streams).acknowledge(GroupEventListener.CONSUMER_GROUP, event);
    }

    private static MapRecord<String, String, String> record(Map<String, String> fields) {
        return StreamRecords.newRecord()
                .in(GroupEventListener.STREAM)
                .withId(RecordId.of(EVENT_MILLIS, 0))
                .ofMap(fields);
    }
}
