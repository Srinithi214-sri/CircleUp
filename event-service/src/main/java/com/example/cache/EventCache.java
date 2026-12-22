package com.example.cache;

import com.example.dto.EventResponse;
import com.example.dto.RSVPSummaryResponse;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Cache-aside storage for event response data; PostgreSQL remains authoritative. */
@Slf4j
@Component
public class EventCache {
    private static final TypeReference<List<EventResponse>> EVENT_LIST_TYPE = new TypeReference<>() { };

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final Duration eventTtl;
    private final Duration groupEventsTtl;
    private final Duration rsvpCountsTtl;

    public EventCache(StringRedisTemplate redisTemplate, ObjectMapper objectMapper,
                      @Value("${event.cache.event-ttl}") Duration eventTtl,
                      @Value("${event.cache.group-events-ttl}") Duration groupEventsTtl,
                      @Value("${event.cache.rsvp-counts-ttl}") Duration rsvpCountsTtl) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.eventTtl = eventTtl;
        this.groupEventsTtl = groupEventsTtl;
        this.rsvpCountsTtl = rsvpCountsTtl;
    }

    public Optional<EventResponse> getEvent(UUID eventId) {
        // Read the serialized event response and treat a missing or unavailable cache as a miss.
        return read(eventKey(eventId), EventResponse.class);
    }

    public void cacheEvent(UUID eventId, EventResponse event) {
        // Store only a successful event response, with the configured event detail lifetime.
        write(eventKey(eventId), event, eventTtl);
    }

    public Optional<List<EventResponse>> getGroupEvents(UUID groupId) {
        // Deserialize the cached group event list when it is present.
        return read(eventListKey(groupId), EVENT_LIST_TYPE);
    }

    public void cacheGroupEvents(UUID groupId, List<EventResponse> events) {
        // Cache the database result, including an empty list, for the shorter list lifetime.
        write(eventListKey(groupId), events, groupEventsTtl);
    }

    public Optional<RSVPSummaryResponse> getRsvpCounts(UUID eventId) {
        // Return the cached YES, NO, MAYBE, and total response counts when available.
        return read(rsvpCountsKey(eventId), RSVPSummaryResponse.class);
    }

    public void cacheRsvpCounts(UUID eventId, RSVPSummaryResponse counts) {
        // Keep RSVP counts briefly because RSVP activity can change frequently.
        write(rsvpCountsKey(eventId), counts, rsvpCountsTtl);
    }

    public void invalidateGroupEventsAfterCommit(UUID groupId) {
        // Remove the group's cached list only after its event write is committed.
        afterCommit(() -> delete(eventListKey(groupId)));
    }

    public void invalidateEventAndGroupAfterCommit(UUID eventId, UUID groupId) {
        // Clear both views so future reads reload updated event data from PostgreSQL.
        afterCommit(() -> {
            delete(eventKey(eventId));
            delete(eventListKey(groupId));
        });
    }

    public void invalidateDeletedEventAfterCommit(UUID eventId, UUID groupId) {
        // Remove every cached view tied to the deleted event after the database commit.
        afterCommit(() -> {
            delete(eventKey(eventId));
            delete(eventListKey(groupId));
            delete(rsvpCountsKey(eventId));
        });
    }

    public void invalidateRsvpCountsAfterCommit(UUID eventId) {
        // Ensure the next poll calculates counts from committed RSVP rows.
        afterCommit(() -> delete(rsvpCountsKey(eventId)));
    }

    private <T> Optional<T> read(String key, Class<T> valueType) {
        try {
            // Fetch the raw JSON value from Valkey before attempting deserialization.
            String value = redisTemplate.opsForValue().get(key);
            if (value == null) return Optional.empty();
            try {
                return Optional.ofNullable(objectMapper.readValue(value, valueType));
            } catch (JsonProcessingException exception) {
                // Discard malformed data and let the caller reload from PostgreSQL.
                delete(key);
                return Optional.empty();
            }
        } catch (RuntimeException exception) {
            log.warn("Valkey read failed for cache key {}; using PostgreSQL", key);
            return Optional.empty();
        }
    }

    private <T> Optional<T> read(String key, TypeReference<T> valueType) {
        try {
            // Use a type reference to preserve the element type in cached collections.
            String value = redisTemplate.opsForValue().get(key);
            if (value == null) return Optional.empty();
            try {
                return Optional.ofNullable(objectMapper.readValue(value, valueType));
            } catch (JsonProcessingException exception) {
                delete(key);
                return Optional.empty();
            }
        } catch (RuntimeException exception) {
            log.warn("Valkey read failed for cache key {}; using PostgreSQL", key);
            return Optional.empty();
        }
    }

    private void write(String key, Object value, Duration ttl) {
        // Null results are deliberately not cached; Redis expiry handles normal cleanup.
        if (value == null) return;
        try {
            redisTemplate.opsForValue().set(key, objectMapper.writeValueAsString(value), ttl);
        } catch (JsonProcessingException | RuntimeException exception) {
            log.warn("Valkey write failed for cache key {}; continuing without cache", key);
        }
    }

    private void delete(String key) {
        try {
            // A failed invalidation must not stop the database operation that just committed.
            redisTemplate.delete(key);
        } catch (RuntimeException exception) {
            log.warn("Valkey invalidation failed for cache key {}", key);
        }
    }

    // Invalidate only after the corresponding database transaction commits.
    private void afterCommit(Runnable invalidation) {
        // Defer invalidation while a transaction is active so a rollback keeps valid cache data.
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            invalidation.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                invalidation.run();
            }
        });
    }

    private String eventKey(UUID eventId) {
        // Use the public cache key format for an individual event.
        return "event:" + eventId;
    }

    private String eventListKey(UUID groupId) {
        // Use the public cache key format for the events belonging to a group.
        return "group:" + groupId + ":events";
    }

    private String rsvpCountsKey(UUID eventId) {
        // Keep RSVP counts separate from event details and poll response data.
        return "event:" + eventId + ":rsvp:counts";
    }
}
