package com.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.Record;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.StringRedisTemplate;

import com.example.entity.Event;
import com.example.entity.EventRsvp;
import com.example.entity.RsvpStatus;
import com.example.groupevents.GroupEventListener;
import com.example.repository.EventRepository;
import com.example.repository.EventRsvpRepository;
import com.example.service.EventService;

// Hands the listener messages directly, as Valkey would, with a fake Valkey connection
class GroupEventListenerTest extends IntegrationTest {

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private EventRsvpRepository eventRsvpRepository;

    @Autowired
    private EventService eventService;

    @Test
    void deletesTheEventsAndRsvpsOfADeletedGroup() {
        UUID deletedGroup = UUID.randomUUID();
        UUID otherGroup = UUID.randomUUID();
        Event withRsvp = save(deletedGroup);
        save(deletedGroup);
        save(otherGroup);
        eventRsvpRepository.save(new EventRsvp(null, withRsvp, UUID.randomUUID(), RsvpStatus.YES, null, null));
        StringRedisTemplate redis = mock(StringRedisTemplate.class, RETURNS_DEEP_STUBS);
        GroupEventListener listener = new GroupEventListener(eventService, redis);

        listener.onMessage(event(Map.of("type", "GROUP_DELETED", "groupId", deletedGroup.toString())));
        // Types this service does not know, and broken messages, are skipped
        listener.onMessage(event(Map.of("type", "GROUP_RENAMED", "groupId", otherGroup.toString())));
        listener.onMessage(event(Map.of("type", "GROUP_DELETED", "groupId", "not-a-uuid")));
        listener.onMessage(event(Map.of("type", "GROUP_DELETED")));

        assertThat(eventRepository.findByGroupIdOrderByEventTimeAsc(deletedGroup)).isEmpty();
        assertThat(eventRepository.findByGroupIdOrderByEventTimeAsc(otherGroup)).hasSize(1);
        assertThat(eventRsvpRepository.count()).isZero();
        // Every message is marked as handled, so none of them is stuck
        verify(redis.opsForStream(), times(4)).acknowledge(eq(GroupEventListener.CONSUMER_GROUP), any(Record.class));
    }

    private Event save(UUID groupId) {
        return eventRepository.save(Event.builder()
                .groupId(groupId)
                .title("Picnic")
                .place("Park")
                .eventTime(LocalDateTime.now().plusDays(1))
                .build());
    }

    private static MapRecord<String, String, String> event(Map<String, String> fields) {
        return StreamRecords.string(fields).withStreamKey(GroupEventListener.STREAM);
    }
}
