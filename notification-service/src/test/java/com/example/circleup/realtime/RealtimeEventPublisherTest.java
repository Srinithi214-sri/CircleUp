package com.example.circleup.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.connection.RedisStreamCommands.XAddOptions;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.core.StreamOperations;
import org.springframework.data.redis.core.StringRedisTemplate;

import com.example.circleup.realtime.delivery.RealtimeEventPublisher;

import tools.jackson.databind.json.JsonMapper;

//Every live update also trims the stream, so it cannot grow until Valkey is full
class RealtimeEventPublisherTest {

    @Test
    @SuppressWarnings("unchecked")
    void keepsOnlyTheNewestMessages() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        StreamOperations<String, Object, Object> stream = mock(StreamOperations.class);
        when(redis.opsForStream()).thenReturn(stream);

        new RealtimeEventPublisher(redis, new JsonMapper())
                .publishToUser(UUID.randomUUID(), "NOTIFICATION_CREATED", Map.of("id", "1"));

        ArgumentCaptor<XAddOptions> options = ArgumentCaptor.forClass(XAddOptions.class);
        verify(stream, timeout(2_000)).add(any(MapRecord.class), options.capture());
        assertThat(options.getValue().getMaxlen()).isEqualTo(10_000);
    }
}
