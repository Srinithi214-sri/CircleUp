package com.example.circleup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.example.circleup.events.Outbox;

//Messages to the other services survive Valkey being down
class OutboxTest extends IntegrationTest {

	@Autowired
	private Outbox outbox;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private PlatformTransactionManager transactionManager;

	@BeforeEach
	void startEmpty() {
		jdbc.update("delete from outbox_events");
		clearInvocations(eventBus);
	}

	@Test
	void waitsWhileValkeyIsDownAndThenSendsEverythingInOrder() {
		doThrow(new RedisConnectionFailureException("down")).when(eventBus).publish(any(), anyMap());
		outbox.add("stream", Map.of("n", "1"));
		outbox.add("stream", Map.of("n", "2"));

		outboxRelay.sendWaiting();
		outboxRelay.sendWaiting();
		assertThat(waiting()).isEqualTo(2);

		clearInvocations(eventBus);
		doNothing().when(eventBus).publish(any(), anyMap());
		outboxRelay.sendWaiting();
		outboxRelay.sendWaiting();

		List<Map<String, String>> sent = sent(2);
		assertThat(sent).extracting(message -> message.get("n")).containsExactly("1", "2");
		assertThat(sent).extracting(message -> message.get("messageId")).doesNotContainNull().doesNotHaveDuplicates();
		assertThat(waiting()).isZero();
	}

	@Test
	void nothingIsSentWhenTheChangeIsNotSaved() {
		assertThatThrownBy(() -> new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
			outbox.add("stream", Map.of("n", "1"));
			throw new IllegalStateException("the change failed");
		})).isInstanceOf(IllegalStateException.class);

		outboxRelay.sendWaiting();
		verify(eventBus, never()).publish(any(), anyMap());
	}

	private int waiting() {
		return jdbc.queryForObject("select count(*) from outbox_events", Integer.class);
	}

	@SuppressWarnings("unchecked")
	private List<Map<String, String>> sent(int count) {
		ArgumentCaptor<Map<String, String>> captor = ArgumentCaptor.forClass(Map.class);
		verify(eventBus, times(count)).publish(any(), captor.capture());
		return captor.getAllValues();
	}
}
