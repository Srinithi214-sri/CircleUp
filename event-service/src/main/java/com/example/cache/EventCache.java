package com.example.cache;

import com.example.dto.EventResponse;
import com.example.dto.PageResponse;
import com.example.dto.RSVPSummaryResponse;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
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
    private static final TypeReference<PageResponse<EventResponse>> EVENT_PAGE_TYPE = new TypeReference<>() { };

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
        return read(eventKey(eventId), EventResponse.class);
    }

    public void cacheEvent(UUID eventId, EventResponse event) {
        write(eventKey(eventId), event, eventTtl);
    }

    public Optional<PageResponse<EventResponse>> getGroupEventsPage(UUID groupId, int page, int size, String sort) {
        String key = groupEventsPageKey(groupId, page, size, sort);
        return read(key, EVENT_PAGE_TYPE);
    }

    public void cacheGroupEventsPage(UUID groupId, int page, int size, String sort,
                                     PageResponse<EventResponse> pageResponse) {
        String key = groupEventsPageKey(groupId, page, size, sort);
        write(key, pageResponse, groupEventsTtl);
    }

    public Optional<RSVPSummaryResponse> getRsvpCounts(UUID eventId) {
        return read(rsvpCountsKey(eventId), RSVPSummaryResponse.class);
    }

    public void cacheRsvpCounts(UUID eventId, RSVPSummaryResponse counts) {
        write(rsvpCountsKey(eventId), counts, rsvpCountsTtl);
    }

    public void invalidateGroupEventsAfterCommit(UUID groupId) {
        afterCommit(() -> bumpGroupVersion(groupId));
    }

    public void invalidateEventAndGroupAfterCommit(UUID eventId, UUID groupId) {
        afterCommit(() -> {
            delete(eventKey(eventId));
            bumpGroupVersion(groupId);
        });
    }

    public void invalidateDeletedEventAfterCommit(UUID eventId, UUID groupId) {
        afterCommit(() -> {
            delete(eventKey(eventId));
            delete(rsvpCountsKey(eventId));
            bumpGroupVersion(groupId);
        });
    }

    public void invalidateRsvpCountsAfterCommit(UUID eventId) {
        afterCommit(() -> delete(rsvpCountsKey(eventId)));
    }

    private String groupEventsPageKey(UUID groupId, int page, int size, String sort) {
        String version = readVersion(groupVersionKey(groupId));
        String safeSort = (sort == null || sort.isBlank()) ? "default" : sort.replaceAll("\\s+", "_");
        return "group:" + groupId + ":events:v" + version + ":p" + page + ":s" + size + ":" + safeSort;
    }

    private String readVersion(String key) {
        try {
            String value = redisTemplate.opsForValue().get(key);
            return value == null ? "0" : value;
        } catch (RuntimeException exception) {
            log.warn("Valkey version read failed for key {}; using default", key);
            return "0";
        }
    }

    // Incrementing the version key invalidates all paginated views in O(1) without SCAN/KEYS.
    private void bumpGroupVersion(UUID groupId) {
        String key = groupVersionKey(groupId);
        try {
            redisTemplate.opsForValue().increment(key);
        } catch (RuntimeException exception) {
            log.warn("Valkey version bump failed for key {}", key);
        }
    }

    private <T> Optional<T> read(String key, Class<T> valueType) {
        try {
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

    private <T> Optional<T> read(String key, TypeReference<T> valueType) {
        try {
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
        if (value == null) return;
        try {
            redisTemplate.opsForValue().set(key, objectMapper.writeValueAsString(value), ttl);
        } catch (JsonProcessingException | RuntimeException exception) {
            log.warn("Valkey write failed for cache key {}; continuing without cache", key);
        }
    }

    private void delete(String key) {
        try {
            redisTemplate.delete(key);
        } catch (RuntimeException exception) {
            log.warn("Valkey invalidation failed for cache key {}", key);
        }
    }

    private void afterCommit(Runnable invalidation) {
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
        return "event:" + eventId;
    }

    private String groupVersionKey(UUID groupId) {
        return "group:" + groupId + ":events:ver";
    }

    private String rsvpCountsKey(UUID eventId) {
        return "event:" + eventId + ":rsvp:counts";
    }
}
