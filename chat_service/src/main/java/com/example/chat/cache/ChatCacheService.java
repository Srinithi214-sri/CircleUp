package com.example.chat.cache;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import com.example.chat.message.MessageResponse;
import com.example.chat.message.PollCountsResponse;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/**
 * Valkey cache-aside helper for chat-service.
 * PostgreSQL and owning services remain the source of truth: every cache failure
 * degrades gracefully and logs a warning without breaking user requests.
 */
@Service
public class ChatCacheService {
    private static final Logger log = LoggerFactory.getLogger(ChatCacheService.class);

    private static final TypeReference<Map<String, String>> STRING_MAP_TYPE = new TypeReference<>() { };
    private static final TypeReference<List<MessageResponse>> MESSAGE_LIST_TYPE = new TypeReference<>() { };

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final boolean enabled;
    private final Duration membershipTtl;
    private final Duration membersTtl;
    private final Duration usernameTtl;
    private final Duration recentMessagesTtl;
    private final int recentMessagesLimit;
    private final Duration pollDetailsTtl;
    private final Duration pollCountsTtl;

    public ChatCacheService(
            @Autowired(required = false) StringRedisTemplate redis,
            @Value("${chat.cache.enabled:true}") boolean enabled,
            @Value("${chat.cache.membership-ttl:5m}") Duration membershipTtl,
            @Value("${chat.cache.members-ttl:5m}") Duration membersTtl,
            @Value("${chat.cache.username-ttl:15m}") Duration usernameTtl,
            @Value("${chat.cache.recent-messages-ttl:5m}") Duration recentMessagesTtl,
            @Value("${chat.cache.recent-messages-limit:50}") int recentMessagesLimit,
            @Value("${chat.cache.poll-details-ttl:10m}") Duration pollDetailsTtl,
            @Value("${chat.cache.poll-counts-ttl:1m}") Duration pollCountsTtl) {
        this.redis = redis;
        this.objectMapper = new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        this.enabled = enabled;
        this.membershipTtl = membershipTtl;
        this.membersTtl = membersTtl;
        this.usernameTtl = usernameTtl;
        this.recentMessagesTtl = recentMessagesTtl;
        this.recentMessagesLimit = recentMessagesLimit;
        this.pollDetailsTtl = pollDetailsTtl;
        this.pollCountsTtl = pollCountsTtl;
    }

    // ---- Membership ----

    public Optional<Boolean> getMembership(UUID groupId, UUID userId) {
        return readRaw(membershipKey(groupId, userId)).flatMap(value -> {
            if ("true".equalsIgnoreCase(value)) {
                return Optional.of(Boolean.TRUE);
            }
            if ("false".equalsIgnoreCase(value)) {
                return Optional.of(Boolean.FALSE);
            }
            delete(membershipKey(groupId, userId));
            return Optional.empty();
        });
    }

    public void putMembership(UUID groupId, UUID userId, boolean member) {
        if (!isAvailable()) {
            return;
        }
        String key = membershipKey(groupId, userId);
        String indexKey = groupCachedUsersKey(groupId);
        try {
            redis.opsForValue().set(key, Boolean.toString(member), membershipTtl);
            redis.opsForSet().add(indexKey, userId.toString());
            redis.expire(indexKey, membershipTtl.plusMinutes(1));
        } catch (RuntimeException exception) {
            log.warn("Valkey write failed for membership key {}: {}", key, exception.getMessage());
        }
    }

    public void evictMember(UUID groupId, UUID userId) {
        delete(membershipKey(groupId, userId));
        delete(membersKey(groupId));
        if (!isAvailable()) {
            return;
        }
        try {
            redis.opsForSet().remove(groupCachedUsersKey(groupId), userId.toString());
        } catch (RuntimeException exception) {
            log.warn("Valkey set remove failed for group {} user {}: {}", groupId, userId, exception.getMessage());
        }
    }

    public Optional<Map<String, String>> getGroupMembers(UUID groupId) {
        return readJson(membersKey(groupId), STRING_MAP_TYPE);
    }

    public void putGroupMembers(UUID groupId, Map<String, String> members) {
        writeJson(membersKey(groupId), members, membersTtl);
    }

    public void evictGroup(UUID groupId) {
        delete(membersKey(groupId));
        delete(recentMessagesKey(groupId));
        if (!isAvailable()) {
            return;
        }
        String indexKey = groupCachedUsersKey(groupId);
        try {
            Set<String> userIds = redis.opsForSet().members(indexKey);
            if (userIds != null && !userIds.isEmpty()) {
                List<String> keys = userIds.stream()
                        .map(id -> membershipKey(groupId, UUID.fromString(id)))
                        .toList();
                redis.delete(keys);
            }
            redis.delete(indexKey);
        } catch (RuntimeException exception) {
            log.warn("Valkey group eviction failed for group {}: {}", groupId, exception.getMessage());
        }
    }

    // ---- Usernames ----

    public Optional<String> getUsername(UUID userId) {
        return readRaw(usernameKey(userId)).filter(name -> !name.isBlank());
    }

    public void putUsername(UUID userId, String username) {
        if (userId == null || username == null || username.isBlank()) {
            return;
        }
        writeRaw(usernameKey(userId), username.trim(), usernameTtl);
    }

    // ---- Recent messages (oldest-first tail, shared across users so myVote is always stripped) ----

    public Optional<List<MessageResponse>> getRecentMessages(UUID groupId) {
        return readJson(recentMessagesKey(groupId), MESSAGE_LIST_TYPE);
    }

    public void putRecentMessages(UUID groupId, List<MessageResponse> messagesOldestFirst) {
        if (messagesOldestFirst == null) {
            return;
        }
        List<MessageResponse> sanitized = messagesOldestFirst.stream()
                .map(MessageResponse::withoutMyVote)
                .toList();
        if (sanitized.size() > recentMessagesLimit) {
            sanitized = sanitized.subList(sanitized.size() - recentMessagesLimit, sanitized.size());
        }
        writeJson(recentMessagesKey(groupId), sanitized, recentMessagesTtl);
    }

    /**
     * Appends a persisted message to the cached tail if one is already present.
     * When the cache is empty we leave it empty so the next history read populates
     * a guaranteed contiguous window from PostgreSQL.
     */
    public void appendRecentMessage(UUID groupId, MessageResponse message) {
        if (!isAvailable() || message == null) {
            return;
        }
        Optional<List<MessageResponse>> existing = getRecentMessages(groupId);
        if (existing.isEmpty()) {
            return;
        }
        List<MessageResponse> updated = new ArrayList<>(existing.get());
        boolean alreadyPresent = updated.stream().anyMatch(item -> item.id().equals(message.id()));
        if (!alreadyPresent) {
            updated.add(message.withoutMyVote());
            updated.sort((a, b) -> Long.compare(a.id(), b.id()));
        }
        putRecentMessages(groupId, updated);
    }

    public void evictRecentMessages(UUID groupId) {
        delete(recentMessagesKey(groupId));
    }

    public int recentMessagesLimit() {
        return recentMessagesLimit;
    }

    // ---- Poll details and counts ----

    public Optional<CachedPollDetails> getPollDetails(UUID eventId) {
        return readJson(pollDetailsKey(eventId), CachedPollDetails.class);
    }

    public void putPollDetails(UUID eventId, CachedPollDetails details) {
        writeJson(pollDetailsKey(eventId), details, pollDetailsTtl);
    }

    public void evictPollDetails(UUID eventId) {
        delete(pollDetailsKey(eventId));
    }

    public Optional<PollCountsResponse> getPollCounts(UUID eventId) {
        return readJson(pollCountsKey(eventId), PollCountsResponse.class);
    }

    public void putPollCounts(UUID eventId, PollCountsResponse counts) {
        writeJson(pollCountsKey(eventId), counts, pollCountsTtl);
    }

    public void evictPollCounts(UUID eventId) {
        delete(pollCountsKey(eventId));
    }

    // ---- Internal helpers ----

    private boolean isAvailable() {
        return enabled && redis != null;
    }

    private Optional<String> readRaw(String key) {
        if (!isAvailable()) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(redis.opsForValue().get(key));
        } catch (RuntimeException exception) {
            log.warn("Valkey read failed for key {}; falling back to source of truth", key);
            return Optional.empty();
        }
    }

    private void writeRaw(String key, String value, Duration ttl) {
        if (!isAvailable() || value == null) {
            return;
        }
        try {
            redis.opsForValue().set(key, value, ttl);
        } catch (RuntimeException exception) {
            log.warn("Valkey write failed for key {}; continuing without cache", key);
        }
    }

    private <T> Optional<T> readJson(String key, Class<T> type) {
        Optional<String> raw = readRaw(key);
        if (raw.isEmpty()) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(objectMapper.readValue(raw.get(), type));
        } catch (JsonProcessingException exception) {
            log.warn("Corrupt Valkey JSON at key {}; evicting", key);
            delete(key);
            return Optional.empty();
        }
    }

    private <T> Optional<T> readJson(String key, TypeReference<T> type) {
        Optional<String> raw = readRaw(key);
        if (raw.isEmpty()) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(objectMapper.readValue(raw.get(), type));
        } catch (JsonProcessingException exception) {
            log.warn("Corrupt Valkey JSON at key {}; evicting", key);
            delete(key);
            return Optional.empty();
        }
    }

    private void writeJson(String key, Object value, Duration ttl) {
        if (!isAvailable() || value == null) {
            return;
        }
        try {
            redis.opsForValue().set(key, objectMapper.writeValueAsString(value), ttl);
        } catch (JsonProcessingException | RuntimeException exception) {
            log.warn("Valkey write failed for key {}; continuing without cache", key);
        }
    }

    private void delete(String key) {
        if (!isAvailable()) {
            return;
        }
        try {
            redis.delete(key);
        } catch (RuntimeException exception) {
            log.warn("Valkey delete failed for key {}", key);
        }
    }

    static String membershipKey(UUID groupId, UUID userId) {
        return "chat:group:" + groupId + ":member:" + userId;
    }

    static String groupCachedUsersKey(UUID groupId) {
        return "chat:group:" + groupId + ":cached-users";
    }

    static String membersKey(UUID groupId) {
        return "chat:group:" + groupId + ":members";
    }

    static String usernameKey(UUID userId) {
        return "chat:user:" + userId + ":name";
    }

    static String recentMessagesKey(UUID groupId) {
        return "chat:group:" + groupId + ":recent";
    }

    static String pollDetailsKey(UUID eventId) {
        return "chat:poll:" + eventId + ":details";
    }

    static String pollCountsKey(UUID eventId) {
        return "chat:poll:" + eventId + ":counts";
    }

    public static List<MessageResponse> emptyRecent() {
        return Collections.emptyList();
    }

    public record CachedPollDetails(
            UUID eventId,
            UUID groupId,
            Long messageId,
            String title,
            String description,
            String location,
            String startDateTime,
            String endDateTime,
            String eventStatus) {
    }
}
