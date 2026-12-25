package com.example.circleup.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import java.lang.reflect.Type;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;

//One test browser: its STOMP session, the ERROR frames it got, and whether the server closed it
class TestConnection extends StompSessionHandlerAdapter {

    private static final long WAIT_SECONDS = 5;

    private CompletableFuture<StompSession> connecting;
    //The "message" header of the first ERROR frame the server sent
    final CompletableFuture<String> error = new CompletableFuture<>();
    //Completes when the connection is lost without the client closing it
    final CompletableFuture<Throwable> closed = new CompletableFuture<>();

    void start(CompletableFuture<StompSession> connecting) {
        this.connecting = connecting;
    }

    StompSession session() {
        try {
            return connecting.get(WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new AssertionError("The server did not accept the connection", e);
        }
    }

    String awaitError() {
        try {
            return error.get(WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new AssertionError("Expected an ERROR frame from the server", e);
        }
    }

    //Messages arriving on a destination, as JSON maps
    BlockingQueue<Map<String, Object>> subscribe(String destination) {
        BlockingQueue<Map<String, Object>> received = new LinkedBlockingQueue<>();
        session().subscribe(destination, new StompFrameHandler() {
            @Override
            public Type getPayloadType(StompHeaders headers) {
                return Map.class;
            }

            @Override
            @SuppressWarnings("unchecked")
            public void handleFrame(StompHeaders headers, Object payload) {
                received.add((Map<String, Object>) payload);
            }
        });
        return received;
    }

    void send(String destination, Object payload) {
        session().send(destination, payload);
    }

    //Asks for a destination the server should refuse, and returns the problem it reports on /user/queue/errors
    Map<String, Object> refusedSubscription(String destination) {
        BlockingQueue<Map<String, Object>> errors = subscribe("/user/queue/errors");
        subscribe(destination);
        try {
            Map<String, Object> problem = errors.poll(WAIT_SECONDS, TimeUnit.SECONDS);
            assertThat(problem).as("a problem on /user/queue/errors").isNotNull();
            return problem;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    void disconnect() {
        if (connecting != null && connecting.isDone() && !connecting.isCompletedExceptionally()) {
            StompSession session = connecting.join();
            try {
                if (session.isConnected()) {
                    session.disconnect();
                }
            } catch (RuntimeException e) {
                //The server closed it already
            }
        }
    }

    //Subscribing happens in the background on the server, so keep triggering the message until it arrives
    static Map<String, Object> receiveWhileRepeating(Runnable trigger, BlockingQueue<Map<String, Object>> queue) {
        for (int attempt = 0; attempt < 50; attempt++) {
            trigger.run();
            try {
                Map<String, Object> message = queue.poll(100, TimeUnit.MILLISECONDS);
                if (message != null) {
                    return message;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return fail("Nothing arrived");
    }

    static void assertNothingArrives(BlockingQueue<Map<String, Object>> queue) throws InterruptedException {
        assertThat(queue.poll(500, TimeUnit.MILLISECONDS)).isNull();
    }

    // --- StompSessionHandler: how Spring's client tells us what happened ---

    @Override
    public Type getPayloadType(StompHeaders headers) {
        return Map.class; //The body of an ERROR frame is a JSON problem description
    }

    //Frames that no subscription handles reach the session handler: here, only ERROR frames
    @Override
    public void handleFrame(StompHeaders headers, Object payload) {
        error.complete(headers.getFirst("message"));
    }

    @Override
    public void handleException(StompSession session, StompCommand command, StompHeaders headers,
                                byte[] payload, Throwable exception) {
        if (command == StompCommand.ERROR) {
            error.complete(headers.getFirst("message"));
        }
    }

    @Override
    public void handleTransportError(StompSession session, Throwable exception) {
        closed.complete(exception);
    }
}
