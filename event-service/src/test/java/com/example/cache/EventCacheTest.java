package com.example.cache;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.dto.EventResponse;
import com.example.dto.PageResponse;
import com.example.entity.EventStatus;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

@ExtendWith(MockitoExtension.class)
class EventCacheTest {
    @Mock StringRedisTemplate redis;
    @Mock ValueOperations<String, String> valueOps;

    private EventCache cache;
    private ObjectMapper mapper;

    @BeforeEach
    void setUp() {
        mapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        lenient().when(redis.opsForValue()).thenReturn(valueOps);
        cache = new EventCache(redis, mapper,
                Duration.ofMinutes(5), Duration.ofMinutes(2), Duration.ofMinutes(1));
    }

    @Test
    void returnsCachedEventAndFallsBackGracefullyWhenValkeyIsDown() throws Exception {
        UUID eventId = UUID.randomUUID();
        EventResponse event = new EventResponse(eventId, UUID.randomUUID(), UUID.randomUUID(), "Match",
                null, "Field", Instant.parse("2027-01-10T10:00:00Z"),
                Instant.parse("2027-01-10T12:00:00Z"), EventStatus.SCHEDULED,
                Instant.parse("2026-12-25T10:00:00Z"), Instant.parse("2026-12-25T10:00:00Z"));
        when(valueOps.get("event:" + eventId)).thenReturn(mapper.writeValueAsString(event));

        Optional<EventResponse> loaded = cache.getEvent(eventId);
        assertTrue(loaded.isPresent());
        assertEquals(eventId, loaded.get().eventId());

        when(valueOps.get("event:" + eventId)).thenThrow(new RuntimeException("Connection refused"));
        assertTrue(cache.getEvent(eventId).isEmpty());
    }

    @Test
    void evictsCorruptJsonEntry() {
        UUID eventId = UUID.randomUUID();
        when(valueOps.get("event:" + eventId)).thenReturn("{corrupt-json");

        assertTrue(cache.getEvent(eventId).isEmpty());
        verify(redis).delete("event:" + eventId);
    }

    @Test
    void bumpsGroupVersionToInvalidateAllPaginatedViews() {
        UUID groupId = UUID.randomUUID();
        cache.invalidateGroupEventsAfterCommit(groupId);
        verify(valueOps).increment("group:" + groupId + ":events:ver");
    }

    @Test
    void cachesPaginatedGroupEventsWithVersionAndPaginationInKey() throws Exception {
        UUID groupId = UUID.randomUUID();
        PageResponse<EventResponse> page = new PageResponse<>(List.of(), 1, 20, 0, 0, false);
        when(valueOps.get("group:" + groupId + ":events:ver")).thenReturn("3");

        cache.cacheGroupEventsPage(groupId, 1, 20, "startDateTime: ASC", page);

        verify(valueOps).set(
                org.mockito.ArgumentMatchers.eq("group:" + groupId + ":events:v3:p1:s20:startDateTime:_ASC"),
                anyString(), any(Duration.class));
    }
}
