package com.example.circleup.events;

import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.RedisStreamCommands.XAddOptions;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

//Adds messages to a Valkey stream: a list that only grows, which any number of services can read
//at their own pace. Kept apart from GroupEventPublisher so the tests can replace it.
@Component
public class EventBus {

    private static final Logger log = LoggerFactory.getLogger(EventBus.class);

    //Keep about the newest 10,000 messages per stream, so Valkey does not fill up
    private static final XAddOptions KEEP_NEWEST = XAddOptions.maxlen(10_000).approximateTrimming(true);

    private final StringRedisTemplate redis;

    public EventBus(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public void publish(String stream, Map<String, String> fields) {
        try {
            redis.opsForStream().add(StreamRecords.string(fields).withStreamKey(stream), KEEP_NEWEST);
        } catch (RuntimeException e) {
            //The change is already saved, so the request should not fail. The message is lost, though:
            //the other services find out later, when they ask about the group and get NOT_FOUND.
            log.error("Could not publish {} to {}", fields, stream, e);
        }
    }
}
