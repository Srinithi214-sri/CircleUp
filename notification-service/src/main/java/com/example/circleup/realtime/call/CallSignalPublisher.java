package com.example.circleup.realtime.call;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import tools.jackson.databind.json.JsonMapper;

//Puts a call signal on Valkey's circleup:call-signals channel, where every copy of this service hears it.
//Kept apart from CallSignalRelay so the tests can replace it.
//
//Why pub/sub here and not a stream: a call signal is only useful for a few seconds and has exactly one
//receiver. Pub/sub delivers it to whoever is listening right now and keeps nothing.
@Component
public class CallSignalPublisher {

    public static final String CHANNEL = "circleup:call-signals";

    private final StringRedisTemplate redis;
    private final JsonMapper jsonMapper;

    public CallSignalPublisher(StringRedisTemplate redis, JsonMapper jsonMapper) {
        this.redis = redis;
        this.jsonMapper = jsonMapper;
    }

    //Throws a RuntimeException when Valkey cannot be reached
    public void publish(RelayedCallSignal signal) {
        redis.convertAndSend(CHANNEL, jsonMapper.writeValueAsString(signal));
    }
}
