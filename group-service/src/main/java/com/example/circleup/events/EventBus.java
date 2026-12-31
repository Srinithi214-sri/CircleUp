package com.example.circleup.events;

import java.util.Map;

import org.springframework.data.redis.connection.RedisStreamCommands.XAddOptions;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

//Adds messages to a Valkey stream: a list that only grows, which any number of services can read
//at their own pace. Kept apart from OutboxRelay so the tests can replace it.
@Component
public class EventBus {

    //Keep about the newest 10,000 messages per stream, so Valkey does not fill up
    private static final XAddOptions KEEP_NEWEST = XAddOptions.maxlen(10_000).approximateTrimming(true);

    private final StringRedisTemplate redis;

    public EventBus(StringRedisTemplate redis) {
        this.redis = redis;
    }

    //Throws when Valkey cannot be reached: OutboxRelay then tries again later
    public void publish(String stream, Map<String, String> fields) {
        redis.opsForStream().add(StreamRecords.string(fields).withStreamKey(stream), KEEP_NEWEST);
    }
}
