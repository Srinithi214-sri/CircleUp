package com.example.circleup.events;

import java.time.Duration;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.RedisStreamCommands.XAddOptions;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.PendingMessage;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.StreamOperations;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

//Second chances for group events that were read but never finished: the database was down, or the copy of this
//service that was working on it stopped halfway. Valkey keeps those on a "pending" list and does not hand them
//out again by itself, so without this they would be lost.
@Component
@ConditionalOnProperty(name = "circleup.events.enabled", havingValue = "true", matchIfMissing = true)
public class PendingEvents {

    //Where events go that still fail after a day, so a person can look at them
    public static final String FAILED_STREAM = GroupEventListener.STREAM + ":failed:notification-service";

    //Leave a message alone this long first: another copy may still be working on it
    private static final Duration WAIT = Duration.ofMinutes(1);
    private static final Duration GIVE_UP_AFTER = Duration.ofDays(1);
    private static final int BATCH = 100;

    private static final Logger log = LoggerFactory.getLogger(PendingEvents.class);

    private final StringRedisTemplate redis;
    private final GroupEventListener listener;

    public PendingEvents(StringRedisTemplate redis, GroupEventListener listener) {
        this.redis = redis;
        this.listener = listener;
    }

    @Scheduled(fixedDelayString = "PT30S", initialDelayString = "PT30S")
    public void retry() {
        try {
            retry(WAIT, GIVE_UP_AFTER);
        } catch (RuntimeException e) {
            log.warn("Could not look for unfinished group events, trying again in 30 seconds: {}", e.getMessage());
        }
    }

    void retry(Duration wait, Duration giveUpAfter) {
        StreamOperations<String, String, String> streams = redis.opsForStream();
        //Page through the whole list: a hundred hopeless messages must not hide the ones behind them
        Range<String> range = Range.unbounded();
        while (true) {
            List<PendingMessage> page = streams.pending(GroupEventListener.STREAM, GroupEventListener.CONSUMER_GROUP,
                    range, BATCH).stream().toList();
            for (PendingMessage pending : page) {
                if (pending.getElapsedTimeSinceLastDelivery().compareTo(wait) >= 0) {
                    retry(streams, pending.getId(), wait, giveUpAfter);
                }
            }
            if (page.size() < BATCH) {
                return;
            }
            range = Range.rightUnbounded(Range.Bound.exclusive(page.getLast().getIdAsString()));
        }
    }

    private void retry(StreamOperations<String, String, String> streams, RecordId id, Duration wait,
            Duration giveUpAfter) {
        //Claiming restarts the message's waiting time, so when several copies try this at once only one gets it.
        //Empty: another copy was first, or Valkey no longer has the message.
        List<MapRecord<String, String, String>> claimed = streams.claim(GroupEventListener.STREAM,
                GroupEventListener.CONSUMER_GROUP, "retry", wait, id);
        for (MapRecord<String, String, String> message : claimed) {
            if (System.currentTimeMillis() - id.getTimestamp() < giveUpAfter.toMillis()) {
                listener.onMessage(message);
            } else {
                log.error("Giving up on group event {}; it is now in {}: {}", id, FAILED_STREAM, message.getValue());
                streams.add(StreamRecords.string(message.getValue()).withStreamKey(FAILED_STREAM),
                        XAddOptions.maxlen(1_000).approximateTrimming(true));
                streams.acknowledge(GroupEventListener.CONSUMER_GROUP, message);
            }
        }
    }
}
