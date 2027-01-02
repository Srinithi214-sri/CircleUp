package com.circleup.call_service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

// Keeps the calls in the database and the rooms in LiveKit the same, whatever goes wrong in between: a browser
// that crashed, this service restarting, LiveKit not answering. Several copies of this service can do this at the
// same time, because CallStore locks each call.
//
// With LiveKit's webhooks set up (see LiveKitWebhookController) most changes arrive by themselves, and
// call.check-interval can be longer.
@Component
@ConditionalOnProperty(name = "call.scheduler.enabled", havingValue = "true", matchIfMissing = true)
public class CallMonitor {
    private static final Logger log = LoggerFactory.getLogger(CallMonitor.class);

    /** After this, no login token for the room works any more, so nobody can open it again. */
    static final Duration ROOM_CAN_REOPEN_FOR = LiveKitTokens.VALID_FOR.plusSeconds(30);

    private static final int AT_ONCE = 20;

    private final CallRecordRepository calls;
    private final CallService callService;
    private final CallStore store;
    private final LiveKitRooms rooms;

    public CallMonitor(CallRecordRepository calls, CallService callService, CallStore store, LiveKitRooms rooms) {
        this.calls = calls;
        this.callService = callService;
        this.store = store;
        this.rooms = rooms;
    }

    @Scheduled(fixedDelayString = "${call.check-interval}")
    public void checkActiveCalls() {
        forEach(calls.findByStatus(CallRecord.STATUS_ACTIVE), callService::checkRoom);
    }

    /** Someone with a fresh token could walk back into the room of a call that just ended, so it is closed again. */
    @Scheduled(fixedDelayString = "${call.check-interval}")
    public void closeRoomsOfEndedCalls() {
        forEach(calls.findEndedWithOpenRoom(), call -> {
            Instant askedAt = Instant.now();
            rooms.close(call.getRoomName());
            if (call.getEndedAt().plus(ROOM_CAN_REOPEN_FOR).isBefore(askedAt)) {
                store.roomClosed(call.getCallId());
            }
        });
    }

    // Side by side, so one slow answer from LiveKit does not hold up all the other calls
    private static void forEach(List<CallRecord> calls, Consumer<CallRecord> action) {
        if (calls.isEmpty()) {
            return;
        }
        Semaphore free = new Semaphore(AT_ONCE);
        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            for (CallRecord call : calls) {
                threads.execute(() -> {
                    free.acquireUninterruptibly();
                    try {
                        action.accept(call);
                    } catch (RuntimeException e) {
                        log.warn("Could not check call {}, trying again soon: {}", call.getCallId(), e.getMessage());
                    } finally {
                        free.release();
                    }
                });
            }
        }
    }
}
