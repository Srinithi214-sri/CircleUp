package com.example.chat.ratelimit;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import com.example.chat.exception.ChatException;

/**
 * Per-user STOMP SEND rate limiter backed by Valkey using an atomic Lua fixed-window script.
 * Fails open if Valkey is temporarily unreachable so live chat continues working.
 */
@Component
public class StompRateLimiter {
    private static final Logger log = LoggerFactory.getLogger(StompRateLimiter.class);

    private static final RedisScript<Long> INCREMENT_WITH_TTL_SCRIPT = new DefaultRedisScript<>("""
            local current = redis.call('INCR', KEYS[1])
            if current == 1 then
                redis.call('PEXPIRE', KEYS[1], ARGV[1])
            end
            return current
            """, Long.class);

    private final StringRedisTemplate redis;
    private final boolean enabled;
    private final long sendMaxRequests;
    private final long sendWindowMillis;
    private final long typingMaxRequests;
    private final long typingWindowMillis;

    public StompRateLimiter(StringRedisTemplate redis,
                            boolean enabled,
                            long sendMaxRequests,
                            Duration sendWindow,
                            long typingMaxRequests,
                            Duration typingWindow) {
        this.redis = redis;
        this.enabled = enabled;
        this.sendMaxRequests = Math.max(1, sendMaxRequests);
        this.sendWindowMillis = Math.max(1000L, sendWindow.toMillis());
        this.typingMaxRequests = Math.max(1, typingMaxRequests);
        this.typingWindowMillis = Math.max(1000L, typingWindow.toMillis());
    }

    @Autowired
    public StompRateLimiter(@Autowired(required = false) StringRedisTemplate redis,
                            @Value("${chat.rate-limit.enabled:true}") boolean enabled,
                            @Value("${chat.rate-limit.send-max-requests:20}") long sendMaxRequests,
                            @Value("${chat.rate-limit.send-window:10s}") Duration sendWindow,
                            @Value("${chat.rate-limit.typing-max-requests:15}") long typingMaxRequests,
                            @Value("${chat.rate-limit.typing-window:10s}") Duration typingWindow,
                            @Value("${spring.application.name:chat-service}") String ignored) {
        this(redis, enabled, sendMaxRequests, sendWindow, typingMaxRequests, typingWindow);
    }

    public void checkSendAllowed(UUID userId) {
        check("chat:rl:send:" + userId, sendMaxRequests, sendWindowMillis,
                "You are sending messages too fast. Please wait a moment.");
    }

    public void checkTypingAllowed(UUID userId) {
        check("chat:rl:typing:" + userId, typingMaxRequests, typingWindowMillis,
                "Typing updates are being sent too quickly.");
    }

    public boolean allowTypingQuietly(UUID userId) {
        if (!enabled || redis == null || userId == null) {
            return true;
        }
        try {
            Long count = redis.execute(
                    INCREMENT_WITH_TTL_SCRIPT,
                    List.of("chat:rl:typing:" + userId),
                    String.valueOf(typingWindowMillis));
            return count == null || count <= typingMaxRequests;
        } catch (RuntimeException exception) {
            log.warn("Valkey typing rate-limit check failed; failing open");
            return true;
        }
    }

    private void check(String key, long maxRequests, long windowMillis, String message) {
        if (!enabled || redis == null) {
            return;
        }
        Long count;
        try {
            count = redis.execute(INCREMENT_WITH_TTL_SCRIPT, List.of(key), String.valueOf(windowMillis));
        } catch (RuntimeException exception) {
            log.warn("Valkey STOMP rate-limit check failed for key prefix {}; failing open",
                    key.substring(0, Math.min(key.lastIndexOf(':') + 1, key.length())));
            return;
        }
        if (count != null && count > maxRequests) {
            throw new ChatException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", message);
        }
    }
}
