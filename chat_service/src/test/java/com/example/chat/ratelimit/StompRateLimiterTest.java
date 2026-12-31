package com.example.chat.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpStatus;

import com.example.chat.exception.ChatException;

@ExtendWith(MockitoExtension.class)
class StompRateLimiterTest {
    @Mock private StringRedisTemplate redis;

    @Test
    @SuppressWarnings("unchecked")
    void allowsWithinLimitAndRejectsWhenExceeded() {
        UUID userId = UUID.randomUUID();
        StompRateLimiter limiter = new StompRateLimiter(
                redis, true, 2, Duration.ofSeconds(10), 2, Duration.ofSeconds(10));

        when(redis.execute(any(RedisScript.class), eq(List.of("chat:rl:send:" + userId)), eq("10000")))
                .thenReturn(1L, 2L, 3L);

        assertThatCode(() -> limiter.checkSendAllowed(userId)).doesNotThrowAnyException();
        assertThatCode(() -> limiter.checkSendAllowed(userId)).doesNotThrowAnyException();
        assertThatThrownBy(() -> limiter.checkSendAllowed(userId))
                .isInstanceOf(ChatException.class)
                .satisfies(ex -> {
                    ChatException ce = (ChatException) ex;
                    assertThat(ce.status()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                    assertThat(ce.code()).isEqualTo("RATE_LIMITED");
                });
    }

    @Test
    @SuppressWarnings("unchecked")
    void failsOpenWhenValkeyIsUnavailable() {
        UUID userId = UUID.randomUUID();
        StompRateLimiter limiter = new StompRateLimiter(
                redis, true, 1, Duration.ofSeconds(10), 1, Duration.ofSeconds(10));

        when(redis.execute(any(RedisScript.class), any(), any()))
                .thenThrow(new RedisConnectionFailureException("down"));

        assertThatCode(() -> limiter.checkSendAllowed(userId)).doesNotThrowAnyException();
        assertThat(limiter.allowTypingQuietly(userId)).isTrue();
    }

    @Test
    void disabledLimiterAllowsEverythingWithoutCallingValkey() {
        StompRateLimiter limiter = new StompRateLimiter(
                redis, false, 1, Duration.ofSeconds(10), 1, Duration.ofSeconds(10));
        assertThatCode(() -> limiter.checkSendAllowed(UUID.randomUUID())).doesNotThrowAnyException();
    }
}
