package com.example.circleup.events;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.connection.stream.Consumer;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.StreamOperations;
import org.testcontainers.containers.GenericContainer;

import com.example.circleup.TestContainers;

//Against a real Valkey: an event that could not be handled the first time is not lost
class PendingEventsTest {

	private static final Duration AT_ONCE = Duration.ZERO;
	private static final Duration A_DAY = Duration.ofDays(1);

	private static final GenericContainer<?> VALKEY = TestContainers.newValkey();
	private static LettuceConnectionFactory connections;

	private final StringRedisTemplate redis = new StringRedisTemplate(connections);
	private final StreamOperations<String, String, String> streams = redis.opsForStream();
	private final GroupEventHandler handler = mock(GroupEventHandler.class);
	private final GroupEventListener listener = new GroupEventListener(handler, redis);
	private final PendingEvents pendingEvents = new PendingEvents(redis, listener);

	@BeforeAll
	static void start() {
		VALKEY.start();
		connections = new LettuceConnectionFactory(VALKEY.getHost(), VALKEY.getMappedPort(6379));
		connections.afterPropertiesSet();
		connections.start();
	}

	@AfterAll
	static void stop() {
		connections.destroy();
		VALKEY.stop();
	}

	@BeforeEach
	void emptyStream() {
		redis.delete(List.of(GroupEventListener.STREAM, PendingEvents.FAILED_STREAM));
		streams.createGroup(GroupEventListener.STREAM, ReadOffset.from("0"), GroupEventListener.CONSUMER_GROUP);
	}

	@Test
	void anEventThatFailedIsTriedAgainUntilItWorks() {
		doThrow(new DataAccessResourceFailureException("database down")).when(handler).handle(any(), any(), any());
		publishAndRead("m1");
		assertThat(pending()).isEqualTo(1);

		pendingEvents.retry(AT_ONCE, A_DAY);
		assertThat(pending()).isEqualTo(1);

		doNothing().when(handler).handle(any(), any(), any());
		pendingEvents.retry(AT_ONCE, A_DAY);

		assertThat(pending()).isZero();
		verify(handler, times(3)).handle(eq("m1"), any(), any());
	}

	@Test
	void anEventAnotherCopyIsStillWorkingOnIsLeftAlone() {
		doThrow(new DataAccessResourceFailureException("database down")).when(handler).handle(any(), any(), any());
		publishAndRead("m1");

		pendingEvents.retry(Duration.ofMinutes(1), A_DAY);

		verify(handler, times(1)).handle(any(), any(), any());
		assertThat(pending()).isEqualTo(1);
	}

	@Test
	void anEventThatKeepsFailingIsSetAside() {
		//Read by a copy of the service that then crashed: nothing handled it
		streams.add(GroupEventListener.STREAM, Map.of("type", "GROUP_DELETED", "messageId", "m1"));
		read();

		pendingEvents.retry(AT_ONCE, Duration.ZERO);

		assertThat(pending()).isZero();
		verify(handler, never()).handle(any(), any(), any());
		assertThat(streams.size(PendingEvents.FAILED_STREAM)).isEqualTo(1);
	}

	@Test
	void manyWaitingEventsAreAllTried() {
		for (int i = 0; i < 250; i++) {
			streams.add(GroupEventListener.STREAM, Map.of("type", "MEMBER_ADDED", "messageId", "m" + i));
		}
		read();

		pendingEvents.retry(AT_ONCE, A_DAY);

		verify(handler, times(250)).handle(any(), any(), any());
		assertThat(pending()).isZero();
	}

	private void publishAndRead(String messageId) {
		streams.add(GroupEventListener.STREAM, Map.of("type", "MEMBER_ADDED", "messageId", messageId));
		read().forEach(listener::onMessage);
	}

	private List<MapRecord<String, String, String>> read() {
		return streams.read(Consumer.from(GroupEventListener.CONSUMER_GROUP, "copy-1"),
				StreamOffset.create(GroupEventListener.STREAM, ReadOffset.lastConsumed()));
	}

	private long pending() {
		return streams.pending(GroupEventListener.STREAM, GroupEventListener.CONSUMER_GROUP).getTotalPendingMessages();
	}
}
