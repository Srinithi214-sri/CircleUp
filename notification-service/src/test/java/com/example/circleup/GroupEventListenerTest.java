package com.example.circleup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.Record;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.StringRedisTemplate;

import com.example.circleup.events.GroupEventListener;
import com.example.circleup.model.Notification;
import com.example.circleup.repository.NotificationRepository;
import com.example.circleup.service.NotificationService;

//Hands the listener messages directly, as Valkey would, with a fake Valkey connection
class GroupEventListenerTest extends IntegrationTest {

	@Autowired
	private NotificationRepository notificationRepository;

	@Autowired
	private NotificationService notificationService;

	@Test
	void deletesTheNotificationsOfADeletedGroup() {
		UUID deletedGroup = UUID.randomUUID();
		UUID otherGroup = UUID.randomUUID();
		save(deletedGroup);
		save(deletedGroup);
		save(otherGroup);
		StringRedisTemplate redis = mock(StringRedisTemplate.class, RETURNS_DEEP_STUBS);
		GroupEventListener listener = new GroupEventListener(notificationService, redis);

		listener.onMessage(event(Map.of("type", "GROUP_DELETED", "groupId", deletedGroup.toString())));
		//Types this service does not know, and broken messages, are skipped
		listener.onMessage(event(Map.of("type", "GROUP_RENAMED", "groupId", otherGroup.toString())));
		listener.onMessage(event(Map.of("type", "GROUP_DELETED", "groupId", "not-a-uuid")));
		listener.onMessage(event(Map.of("type", "GROUP_DELETED")));

		assertThat(countFor(deletedGroup)).isZero();
		assertThat(countFor(otherGroup)).isEqualTo(1);
		//Every message is marked as handled, so none of them is stuck
		verify(redis.opsForStream(), times(4)).acknowledge(eq(GroupEventListener.CONSUMER_GROUP), any(Record.class));
	}

	private void save(UUID groupId) {
		Notification notification = new Notification();
		notification.setRecipientId(UUID.randomUUID());
		notification.setSenderId(UUID.randomUUID());
		notification.setGroupId(groupId);
		notification.setType("EVENT");
		notification.setMessage("Picnic on Sunday");
		notification.setCreatedAt(Instant.now());
		notificationRepository.save(notification);
	}

	private long countFor(UUID groupId) {
		return notificationRepository.findAll().stream().filter(n -> n.getGroupId().equals(groupId)).count();
	}

	private static MapRecord<String, String, String> event(Map<String, String> fields) {
		return StreamRecords.string(fields).withStreamKey(GroupEventListener.STREAM);
	}
}
