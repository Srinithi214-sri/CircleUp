package com.example.circleup.realtime.delivery;

import java.time.Duration;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.connection.RedisStreamCommands.TrimOptions;
import org.springframework.data.redis.connection.RedisStreamCommands.XTrimOptions;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

// Keeps approximately the latest five minutes of real-time events.
// Uses Valkey time and exact MINID trimming every 30 seconds.
// Only circleup:realtime-events is trimmed; other streams are untouched.
// Disabled when circleup.events.enabled=false.

@Component
@EnableScheduling
@ConditionalOnProperty(name = "circleup.events.enabled", havingValue = "true", matchIfMissing = true)
public class RealtimeStreamRetention {

    public static final Duration RETENTION = Duration.ofMinutes(5);
    public static final long INTERVAL_SECONDS = 30;

    private static final Logger log = LoggerFactory.getLogger(RealtimeStreamRetention.class);

    private final StringRedisTemplate redis;

    public RealtimeStreamRetention(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Scheduled(fixedDelay = INTERVAL_SECONDS, timeUnit = TimeUnit.SECONDS)
    public void trimOldEntries() {
        try {
            Long valkeyNow = redis.execute(
                    (RedisCallback<Long>) connection -> connection.serverCommands().time(TimeUnit.MILLISECONDS));
            if (valkeyNow == null) {
                log.warn("Valkey did not say what time it is; not trimming {} this time", RealtimeStreamListener.STREAM);
                return;
            }
            Long removed = redis.opsForStream().trim(RealtimeStreamListener.STREAM, trimOptions(cutoffMillis(valkeyNow)));
            log.debug("Removed {} entries older than {} from {}", removed, RETENTION, RealtimeStreamListener.STREAM);
        } catch (RuntimeException e) {
            //Valkey down or restarting: the entries stay until a later run succeeds. Nothing else depends on this.
            log.warn("Could not trim {} in Valkey, trying again in {} seconds: {}",
                    RealtimeStreamListener.STREAM, INTERVAL_SECONDS, e.getMessage());
        }
    }

    //Entries with an id below "<cutoff>-0" are removed
    static long cutoffMillis(long valkeyNowMillis) {
        return valkeyNowMillis - RETENTION.toMillis();
    }

    //MINID = <cutoff>-0, exact, no LIMIT, no deletion policy (that one is a Redis 8.2 option Valkey may not know)
    static XTrimOptions trimOptions(long cutoffMillis) {
        return XTrimOptions.trim(TrimOptions.minId(RecordId.of(cutoffMillis, 0)).exact());
    }
}
