package com.example.circleup.realtime;

import static com.example.circleup.realtime.TestConnection.assertNothingArrives;
import static com.example.circleup.realtime.TestConnection.receiveWhileRepeating;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;

import org.junit.jupiter.api.Test;

//Messages other services put on circleup:realtime-events reach the right browsers, unchanged
class DeliveryTest extends RealtimeTest {

    private final UUID asha = UUID.randomUUID();
    private final UUID rahul = UUID.randomUUID();

    @Test
    void aUserMessageReachesOnlyThatUser() throws Exception {
        BlockingQueue<Map<String, Object>> ashas = connected(asha).subscribe("/user/queue/updates");
        BlockingQueue<Map<String, Object>> rahuls = connected(rahul).subscribe("/user/queue/updates");
        //Make sure both subscriptions are active before the real check
        receiveWhileRepeating(() -> publishRealtimeEvent("PING", "user:" + asha, "{}"), ashas);
        receiveWhileRepeating(() -> publishRealtimeEvent("PING", "user:" + rahul, "{}"), rahuls);
        ashas.clear();
        rahuls.clear();

        publishRealtimeEvent("EXPENSE_ADDED", "user:" + asha, "{\"amount\":450.5,\"tags\":[\"food\"]}");

        Map<String, Object> message = ashas.poll(5, java.util.concurrent.TimeUnit.SECONDS);
        assertThat(message).containsEntry("type", "EXPENSE_ADDED");
        assertThat(message.get("payload")).isEqualTo(Map.of("amount", 450.5, "tags", java.util.List.of("food")));
        assertNothingArrives(rahuls);
    }

    @Test
    void reachesEveryConnectionOfThatUser() {
        BlockingQueue<Map<String, Object>> laptop = connected(asha).subscribe("/user/queue/updates");
        BlockingQueue<Map<String, Object>> phone = connected(asha).subscribe("/user/queue/updates");

        receiveWhileRepeating(() -> publishRealtimeEvent("PING", "user:" + asha, "{}"), laptop);
        receiveWhileRepeating(() -> publishRealtimeEvent("PING", "user:" + asha, "{}"), phone);
    }

    @Test
    void skipsMessagesThatCannotBeDelivered() {
        //None of these may throw: a bad message must not stop the stream for everyone else
        publishRealtimeEvent("CHAT_MESSAGE", "group:not-a-uuid", "{}");
        publishRealtimeEvent("CHAT_MESSAGE", "everyone", "{}");
        publishRealtimeEvent("CHAT_MESSAGE", "user:" + asha, "this is not json");
        realtimeEvents.onMessage(record("circleup:realtime-events", Map.of("type", "CHAT_MESSAGE")));

        BlockingQueue<Map<String, Object>> ashas = connected(asha).subscribe("/user/queue/updates");
        receiveWhileRepeating(() -> publishRealtimeEvent("PING", "user:" + asha, "{}"), ashas);
    }
}
