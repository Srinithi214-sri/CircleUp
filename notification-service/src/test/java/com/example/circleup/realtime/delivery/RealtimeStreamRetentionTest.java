package com.example.circleup.realtime.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisServerCommands;
import org.springframework.data.redis.connection.RedisStreamCommands.MinIdTrimStrategy;
import org.springframework.data.redis.connection.RedisStreamCommands.TrimOperator;
import org.springframework.data.redis.connection.RedisStreamCommands.TrimOptions;
import org.springframework.data.redis.connection.RedisStreamCommands.XTrimOptions;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StreamOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;

import com.example.circleup.config.SchedulingConfiguration;

import tools.jackson.databind.json.JsonMapper;

//RealtimeStreamRetention against a mocked Valkey: no real Valkey is touched (one may be running on this machine)
class RealtimeStreamRetentionTest {

    //Valkey's TIME, in milliseconds, as the mocked connection reports it
    private static final long VALKEY_NOW = 1_798_000_000_123L;
    private static final long FIVE_MINUTES = 5 * 60 * 1000;

    private StringRedisTemplate redis;
    private StreamOperations<String, Object, Object> streams;
    private RedisServerCommands serverCommands;
    private RealtimeStreamRetention retention;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void mockValkey() {
        redis = mock(StringRedisTemplate.class);
        streams = mock(StreamOperations.class);
        serverCommands = mock(RedisServerCommands.class);
        RedisConnection connection = mock(RedisConnection.class);

        when(connection.serverCommands()).thenReturn(serverCommands);
        when(serverCommands.time(TimeUnit.MILLISECONDS)).thenReturn(VALKEY_NOW);
        //Run the callback the class hands to execute() on the mocked connection, as RedisTemplate would
        when(redis.execute(any(RedisCallback.class)))
                .thenAnswer(call -> call.<RedisCallback<?>>getArgument(0).doInRedis(connection));
        when(redis.opsForStream()).thenReturn(streams);
        when(streams.trim(anyString(), any(XTrimOptions.class))).thenReturn(3L);

        retention = new RealtimeStreamRetention(redis);
    }

    @Test
    void cutoffIsValkeyTimeMinusFiveMinutes() {
        assertThat(RealtimeStreamRetention.RETENTION).hasMinutes(5);
        assertThat(RealtimeStreamRetention.cutoffMillis(VALKEY_NOW)).isEqualTo(VALKEY_NOW - FIVE_MINUTES);

        retention.trimOldEntries();

        //The time comes from Valkey (TIME), not from this JVM
        verify(serverCommands).time(TimeUnit.MILLISECONDS);
        assertThat(minIdOf(capturedTrim())).isEqualTo(RecordId.of(VALKEY_NOW - FIVE_MINUTES, 0));
    }

    @Test
    void trimsExactlyByMinIdWithoutApproximationOrLimit() {
        retention.trimOldEntries();

        TrimOptions options = capturedTrim().getTrimOptions();
        assertThat(options.getTrimStrategy()).isInstanceOf(MinIdTrimStrategy.class);
        assertThat(options.getTrimOperator()).isEqualTo(TrimOperator.EXACT);
        assertThat(options.hasLimit()).isFalse();
        //Deletion policies are a Redis 8.2 option, so none is sent to Valkey
        assertThat(options.hasDeletionPolicy()).isFalse();
    }

    @Test
    void entriesFromTheCutoffMillisecondOnAreKept() {
        //MINID removes ids below the threshold; "<ms>-0" keeps every entry of that millisecond, whatever its sequence
        RecordId threshold = minIdOf(RealtimeStreamRetention.trimOptions(VALKEY_NOW - FIVE_MINUTES));
        assertThat(threshold.getTimestamp()).isEqualTo(VALKEY_NOW - FIVE_MINUTES);
        assertThat(threshold.getSequence()).isZero();
    }

    @Test
    void onlyTheRealtimeEventsStreamIsTrimmed() {
        retention.trimOldEntries();

        verify(streams).trim(eq("circleup:realtime-events"), any(XTrimOptions.class));
        verify(streams, never()).trim(eq("circleup:group-events"), any(XTrimOptions.class));
        //No other stream command (add, read, delete, acknowledge...) and no other trim
        verifyNoMoreInteractions(streams);
        //Nothing but TIME (through execute) and the one trim through opsForStream
        verify(redis).execute(any(RedisCallback.class));
        verify(redis).opsForStream();
        verifyNoMoreInteractions(redis);
    }

    @Test
    void valkeyBeingDownIsLoggedNotThrown() {
        when(redis.execute(any(RedisCallback.class))).thenThrow(new RedisConnectionFailureException("Valkey is down"));

        assertThatNoException().isThrownBy(retention::trimOldEntries);
        verify(streams, never()).trim(anyString(), any(XTrimOptions.class));
    }

    @Test
    void aFailedTrimIsLoggedNotThrown() {
        when(streams.trim(anyString(), any(XTrimOptions.class)))
                .thenThrow(new RedisConnectionFailureException("Connection reset"));

        assertThatNoException().isThrownBy(retention::trimOldEntries);
    }

    @Test
    void noTimeFromValkeyMeansNoTrim() {
        when(serverCommands.time(TimeUnit.MILLISECONDS)).thenReturn(null);

        assertThatNoException().isThrownBy(retention::trimOldEntries);
        verify(streams, never()).trim(anyString(), any(XTrimOptions.class));
    }

    @Test
    void theNextRunRetriesAfterAFailure() {
        when(streams.trim(anyString(), any(XTrimOptions.class)))
                .thenThrow(new RedisConnectionFailureException("Valkey is restarting"))
                .thenReturn(7L);

        retention.trimOldEntries();
        retention.trimOldEntries();

        verify(streams, times(2)).trim(eq(RealtimeStreamListener.STREAM), any(XTrimOptions.class));
    }

    @Test
    void runsEvery30SecondsWithoutOverlapping() throws NoSuchMethodException {
        Method method = RealtimeStreamRetention.class.getMethod("trimOldEntries");
        Scheduled scheduled = method.getAnnotation(Scheduled.class);

        //fixedDelay counts from the end of the previous run, so two runs never overlap (fixedRate could)
        assertThat(scheduled.fixedDelay()).isEqualTo(30);
        assertThat(scheduled.timeUnit()).isEqualTo(TimeUnit.SECONDS);
        assertThat(scheduled.fixedRate()).isEqualTo(-1);
        assertThat(scheduled.cron()).isEmpty();
    }

    @Test
    void offWhenEventsAreDisabled() {
        contextRunner()
                .withPropertyValues("circleup.events.enabled=false")
                .run(context -> assertThat(context).doesNotHaveBean(RealtimeStreamRetention.class));
        verify(redis, never()).execute(any(RedisCallback.class));
    }

    @Test
    void scheduledWhenEventsAreEnabledOrNotConfigured() {
        contextRunner()
                .withPropertyValues("circleup.events.enabled=true")
                .run(context -> {
                    assertThat(context).hasSingleBean(RealtimeStreamRetention.class);
                    //@EnableScheduling picked it up: the first run happens by itself
                    verify(streams, timeout(5_000).atLeastOnce())
                            .trim(eq(RealtimeStreamListener.STREAM), any(XTrimOptions.class));
                });
        //Like ValkeyStreamsConfiguration, the setting defaults to on
        contextRunner().run(context -> assertThat(context).hasSingleBean(RealtimeStreamRetention.class));
    }

    @Test
    void trimsTheSameStreamThatIsPublishedToAndDelivered() {
        //Retention adds nothing to the entry format: publishers write, and the listener reads, the same stream it trims
        RealtimeEventPublisher publisher = new RealtimeEventPublisher(redis, JsonMapper.builder().build());
        try {
            MapRecord<String, String, String> entry =
                    publisher.toRecord(UUID.randomUUID(), "NOTIFICATION_CREATED", Map.of("id", "1"));
            assertThat(entry.getStream()).isEqualTo(RealtimeStreamListener.STREAM);
            assertThat(entry.getValue()).containsOnlyKeys("type", "target", "payload");
        } finally {
            publisher.stop();
        }

        retention.trimOldEntries();
        verify(streams).trim(eq(RealtimeStreamListener.STREAM), any(XTrimOptions.class));
    }

    private ApplicationContextRunner contextRunner() {
        return new ApplicationContextRunner()
                .withBean(StringRedisTemplate.class, () -> redis)
                .withUserConfiguration(SchedulingConfiguration.class, RealtimeStreamRetention.class);
    }

    private XTrimOptions capturedTrim() {
        ArgumentCaptor<XTrimOptions> options = ArgumentCaptor.forClass(XTrimOptions.class);
        verify(streams).trim(eq(RealtimeStreamListener.STREAM), options.capture());
        return options.getValue();
    }

    private static RecordId minIdOf(XTrimOptions options) {
        return ((MinIdTrimStrategy) options.getTrimOptions().getTrimStrategy()).threshold();
    }
}
