package com.example.circleup.realtime;

import static com.example.circleup.realtime.TestConnection.assertNothingArrives;
import static com.example.circleup.realtime.TestConnection.receiveWhileRepeating;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;

import org.junit.jupiter.api.Test;

//Call signals go to the one user they're for, with the sender taken from the token
class CallSignalTest extends RealtimeTest {

    private final UUID caller = UUID.randomUUID();
    private final UUID callee = UUID.randomUUID();
    private final UUID bystander = UUID.randomUUID();

    @Test
    void reachesOnlyTheTargetWithTheSenderFromTheToken() throws Exception {
        TestConnection callerConnection = connected(caller);
        BlockingQueue<Map<String, Object>> calleeCalls = connected(callee).subscribe("/user/queue/call");
        BlockingQueue<Map<String, Object>> bystanderCalls = connected(bystander).subscribe("/user/queue/call");
        //Make sure the bystander's subscription is active, so "nothing arrived" means something
        receiveWhileRepeating(() -> callerConnection.send("/app/call.signal",
                Map.of("toUserId", bystander.toString(), "kind", "RING")), bystanderCalls);
        bystanderCalls.clear();

        //The body claims to come from someone else: that must be ignored
        Map<String, Object> signal = receiveWhileRepeating(() -> callerConnection.send("/app/call.signal", Map.of(
                "toUserId", callee.toString(),
                "kind", "OFFER",
                "fromUserId", bystander.toString(),
                "data", Map.of("sdp", "v=0"))), calleeCalls);

        assertThat(signal)
                .containsEntry("fromUserId", caller.toString())
                .containsEntry("toUserId", callee.toString())
                .containsEntry("kind", "OFFER")
                .containsEntry("data", Map.of("sdp", "v=0"));
        assertNothingArrives(bystanderCalls);
    }

    @Test
    void tellsTheSenderWhenASignalCannotBeRead() throws Exception {
        TestConnection callerConnection = connected(caller);
        BlockingQueue<Map<String, Object>> errors = callerConnection.subscribe("/user/queue/errors");

        Map<String, Object> problem = receiveWhileRepeating(() -> callerConnection.send("/app/call.signal",
                Map.of("toUserId", callee.toString(), "kind", "SHOUT")), errors);

        assertThat(problem).containsEntry("status", 400).containsEntry("title", "Bad Request");
        assertThat((String) problem.get("detail")).contains("kind (RING, ACCEPT");
        //The connection is still usable afterwards
        assertThat(callerConnection.session().isConnected()).isTrue();
    }

    @Test
    void needsATarget() {
        TestConnection callerConnection = connected(caller);
        BlockingQueue<Map<String, Object>> errors = callerConnection.subscribe("/user/queue/errors");

        Map<String, Object> problem = receiveWhileRepeating(
                () -> callerConnection.send("/app/call.signal", Map.of("kind", "RING")), errors);

        assertThat(problem).containsEntry("detail", "A call signal needs toUserId and kind.");
    }
}
