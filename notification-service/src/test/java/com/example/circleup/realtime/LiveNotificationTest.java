package com.example.circleup.realtime;

import static com.example.circleup.realtime.TestConnection.receiveWhileRepeating;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.example.circleup.dto.NotificationResponse;
import com.example.circleup.realtime.delivery.RealtimeEventPublisher;
import com.example.circleup.service.NotificationService;

//The notification side and the WebSocket side agree: an entry RealtimeEventPublisher writes to Valkey
//is one RealtimeStreamListener can read, and it reaches the recipient's browser as a NOTIFICATION_CREATED.
//(NotificationTest checks that a saved notification is handed to the publisher.)
class LiveNotificationTest extends RealtimeTest {

    @Autowired
    private RealtimeEventPublisher publisher;

    @Test
    void aSavedNotificationReachesTheRecipientsBrowser() {
        UUID ravi = UUID.randomUUID();
        UUID id = UUID.randomUUID();
        NotificationResponse notification = new NotificationResponse(id, UUID.randomUUID(), UUID.randomUUID(),
                "EXPENSE", "New expense: Dinner (90.00)", null, false, Instant.parse("2026-12-24T10:15:00Z"));
        BlockingQueue<Map<String, Object>> updates = connected(ravi).subscribe("/user/queue/updates");

        //What Valkey would hand to every copy of the service
        Map<String, Object> message = receiveWhileRepeating(() -> realtimeEvents.onMessage(
                publisher.toRecord(ravi, NotificationService.LIVE_UPDATE_TYPE, notification)), updates);

        assertThat(message).containsEntry("type", "NOTIFICATION_CREATED");
        @SuppressWarnings("unchecked")
        Map<String, Object> payload = (Map<String, Object>) message.get("payload");
        assertThat(payload)
                .containsEntry("id", id.toString())
                .containsEntry("message", "New expense: Dinner (90.00)")
                .containsEntry("read", false)
                .containsEntry("createdAt", "2026-12-24T10:15:00Z");
    }
}
