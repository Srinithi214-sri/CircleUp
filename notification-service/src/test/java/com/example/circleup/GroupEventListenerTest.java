package com.example.circleup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.Record;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.data.redis.core.StringRedisTemplate;

import com.example.circleup.events.GroupChangeNotifier;
import com.example.circleup.events.GroupEventHandler;
import com.example.circleup.events.GroupEventListener;
import com.example.circleup.model.Notification;
import com.example.circleup.push.WebPushService;
import com.example.circleup.repository.HandledEvents;
import com.example.circleup.repository.NotificationRepository;
import com.example.circleup.service.NotificationService;

//Hands the listener messages directly, as Valkey would, with a fake Valkey connection
class GroupEventListenerTest extends IntegrationTest {

	private static final AtomicLong NEXT = new AtomicLong();

	@Autowired
	private NotificationRepository notificationRepository;

	@Autowired
	private NotificationService notificationService;

	@Autowired
	private GroupEventHandler handler;

	@Autowired
	private HandledEvents handledEvents;

	@Test
	void deletesTheNotificationsOfADeletedGroup() {
		UUID deletedGroup = UUID.randomUUID();
		UUID otherGroup = UUID.randomUUID();
		save(deletedGroup);
		save(deletedGroup);
		save(otherGroup);
		StringRedisTemplate redis = mock(StringRedisTemplate.class, RETURNS_DEEP_STUBS);
		GroupEventListener listener = new GroupEventListener(handler, redis);

		listener.onMessage(event(Map.of("type", "GROUP_DELETED", "groupId", deletedGroup.toString())));
		//Events from before group-service told who the members are, and broken messages, are skipped
		listener.onMessage(event(Map.of("type", "GROUP_RENAMED", "groupId", otherGroup.toString())));
		listener.onMessage(event(Map.of("type", "GROUP_DELETED", "groupId", "not-a-uuid")));
		listener.onMessage(event(Map.of("type", "GROUP_DELETED")));

		assertThat(countFor(deletedGroup)).isZero();
		assertThat(countFor(otherGroup)).isEqualTo(1);
		//Every message is marked as handled, so none of them is stuck
		verify(redis.opsForStream(), times(4)).acknowledge(eq(GroupEventListener.CONSUMER_GROUP), any(Record.class));
	}

	@Test
	void tellsEveryoneElseWhatChanged() {
		UUID asha = UUID.randomUUID();
		UUID ravi = UUID.randomUUID();
		UUID meera = UUID.randomUUID();
		String everyone = asha + "," + ravi + "," + meera;

		assertThat(after(ravi, "Ravi", everyone, Map.of("type", "MEMBER_ADDED", "userId", ravi.toString(), "name", "Ravi")))
				.isEqualTo(Map.of(asha, "Ravi joined Trip", meera, "Ravi joined Trip"));
		assertThat(after(ravi, "Ravi", asha + "," + meera,
				Map.of("type", "MEMBER_REMOVED", "userId", ravi.toString(), "name", "Ravi", "removedBy", "")))
				.isEqualTo(Map.of(asha, "Ravi left Trip", meera, "Ravi left Trip"));
		assertThat(after(asha, "Asha", asha + "," + meera,
				Map.of("type", "MEMBER_REMOVED", "userId", ravi.toString(), "name", "Ravi", "removedBy", "Asha")))
				.isEqualTo(Map.of(ravi, "Asha removed you from Trip", meera, "Asha removed Ravi from Trip"));
		assertThat(after(asha, "", everyone, Map.of("type", "GROUP_RENAMED", "oldName", "Goa")))
				.isEqualTo(Map.of(ravi, "Someone renamed Goa to Trip", meera, "Someone renamed Goa to Trip"));
		assertThat(after(asha, "Asha", everyone,
				Map.of("type", "ROLE_CHANGED", "userId", ravi.toString(), "name", "Ravi", "role", "OWNER")))
				.isEqualTo(Map.of(ravi, "Asha made you the owner of Trip", meera, "Asha made Ravi the owner of Trip"));
		assertThat(after(asha, "Asha", everyone,
				Map.of("type", "ROLE_CHANGED", "userId", ravi.toString(), "name", "Ravi", "role", "ADMIN")))
				.isEqualTo(Map.of(ravi, "Asha made you an admin of Trip"));
		assertThat(after(asha, "Asha", everyone, Map.of("type", "GROUP_DELETED")))
				.isEqualTo(Map.of(ravi, "Asha deleted Trip", meera, "Asha deleted Trip"));
		assertThat(after(asha, "Asha", everyone, Map.of("type", "CALL_STARTED"))).isEmpty();
	}

	@Test
	void dispatchesCallStartedToWebPushWithoutSavingABellNotification() {
		UUID groupId = UUID.randomUUID();
		UUID asha = UUID.randomUUID();
		UUID ravi = UUID.randomUUID();
		UUID meera = UUID.randomUUID();
		UUID callId = UUID.randomUUID();
		WebPushService webPush = mock(WebPushService.class);
		GroupChangeNotifier notifier = new GroupChangeNotifier(notificationService, webPush);
		StringRedisTemplate redis = mock(StringRedisTemplate.class, RETURNS_DEEP_STUBS);

		new GroupEventListener(new GroupEventHandler(notificationService, notifier, handledEvents), redis).onMessage(event(Map.of(
				"type", "CALL_STARTED",
				"groupId", groupId.toString(),
				"userId", asha.toString(),
				"name", "Asha",
				"callId", callId.toString(),
				"members", ravi + "," + meera)));

		verify(webPush).sendCallStartedLater(groupId, callId.toString(), asha, "Asha", Set.of(ravi, meera));
		assertThat(countFor(groupId)).isZero();
	}

	@Test
	void theSameEventTwiceNotifiesOnce() {
		UUID groupId = UUID.randomUUID();
		UUID ravi = UUID.randomUUID();
		Map<String, String> fields = Map.of("type", "MEMBER_ADDED", "messageId", UUID.randomUUID().toString(),
				"groupId", groupId.toString(), "groupName", "Trip", "members", ravi + "," + UUID.randomUUID(),
				"actorId", ravi.toString(), "actorName", "Ravi", "userId", ravi.toString(), "name", "Ravi");
		GroupEventListener listener = new GroupEventListener(handler, mock(StringRedisTemplate.class, RETURNS_DEEP_STUBS));

		listener.onMessage(event(fields));
		listener.onMessage(event(fields));

		assertThat(countFor(groupId)).isEqualTo(1);
		verify(realtimeEvents, times(1)).publishToUser(any(), any(), any());
	}

	@Test
	void doesNotRingForACallThatStartedLongAgo() {
		WebPushService webPush = mock(WebPushService.class);
		GroupEventHandler handler = new GroupEventHandler(notificationService,
				new GroupChangeNotifier(notificationService, webPush), handledEvents);
		MapRecord<String, String, String> old = event(Map.of("type", "CALL_STARTED",
				"groupId", UUID.randomUUID().toString(), "userId", UUID.randomUUID().toString(), "name", "Asha",
				"members", UUID.randomUUID().toString()))
				.withId(RecordId.of(Instant.now().minusSeconds(60).toEpochMilli(), 0));

		new GroupEventListener(handler, mock(StringRedisTemplate.class, RETURNS_DEEP_STUBS)).onMessage(old);

		verifyNoInteractions(webPush);
	}

	@Test
	void anEventThatFailedIsNotMarkedAsHandled() {
		GroupEventHandler failing = mock(GroupEventHandler.class);
		doThrow(new DataAccessResourceFailureException("database down")).when(failing).handle(any(), any(), any());
		StringRedisTemplate redis = mock(StringRedisTemplate.class, RETURNS_DEEP_STUBS);

		new GroupEventListener(failing, redis).onMessage(event(Map.of("type", "MEMBER_ADDED")));

		verifyNoInteractions(redis);
	}

	//What each person is told about one event, in a group of its own
	private Map<UUID, String> after(UUID actor, String actorName, String members, Map<String, String> event) {
		UUID groupId = UUID.randomUUID();
		Map<String, String> fields = new HashMap<>(event);
		fields.putAll(Map.of("groupId", groupId.toString(), "groupName", "Trip", "members", members,
				"actorId", actor.toString(), "actorName", actorName));
		new GroupEventListener(handler, mock(StringRedisTemplate.class, RETURNS_DEEP_STUBS))
				.onMessage(event(fields));
		return notificationRepository.findAll().stream().filter(n -> n.getGroupId().equals(groupId))
				.collect(Collectors.toMap(Notification::getRecipientId, Notification::getMessage));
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
		return StreamRecords.string(fields).withStreamKey(GroupEventListener.STREAM)
				.withId(RecordId.of(Instant.now().toEpochMilli(), NEXT.incrementAndGet()));
	}
}
