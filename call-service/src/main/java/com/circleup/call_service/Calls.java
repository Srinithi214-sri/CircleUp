package com.circleup.call_service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

// Knows which circles have a call going on. The first person to join rings everyone else in the circle.
// Every few seconds LiveKit is asked who is still there, and the call ends when nobody is: a browser that is
// closed or loses its connection can't tell us it left, but LiveKit notices.
//
// Kept in memory, so only one instance of this service may run, and calls going on during a restart are forgotten.
@Component
public class Calls {

    private static final Logger log = LoggerFactory.getLogger(Calls.class);

    /** How long someone who asked to join may take to appear in the room. */
    static final Duration TIME_TO_CONNECT = Duration.ofSeconds(20);

    private static final class Call {
        private final UUID startedBy;
        private final String startedByName;
        private volatile List<UUID> others = List.of();
        /** People who asked to join and aren't in the room yet, and when they asked. */
        private final Map<String, Instant> connecting = new ConcurrentHashMap<>();

        private Call(UUID startedBy, String startedByName) {
            this.startedBy = startedBy;
            this.startedByName = startedByName;
        }
    }

    private final Map<UUID, Call> calls = new ConcurrentHashMap<>();
    private final GroupMembershipClient groups;
    private final LiveKitRooms rooms;
    private final CallEvents events;

    public Calls(GroupMembershipClient groups, LiveKitRooms rooms, CallEvents events) {
        this.groups = groups;
        this.rooms = rooms;
        this.events = events;
    }

    /** Someone is about to join the circle's call. Starts it if there is none. */
    public void joining(UUID groupId, UUID userId, String name, String bearerToken) {
        Call started = new Call(userId, name);
        Call call = calls.compute(groupId, (id, current) -> {
            Call open = current == null ? started : current;
            open.connecting.put(userId.toString(), Instant.now());
            return open;
        });
        if (call != started) {
            // They picked up: stop the ringing in their other tabs and devices
            events.toUser(userId, "CALL_JOINED", Map.of("groupId", groupId.toString()));
            return;
        }

        try {
            call.others = groups.members(groupId, bearerToken).stream().filter(id -> !id.equals(userId)).toList();
        } catch (RuntimeException e) {
            log.warn("Nobody was rung for the call in circle {}: could not get its members", groupId, e);
        }
        events.toCircle(groupId, "CALL_STARTED", userId, name, call.others);
        for (UUID other : call.others) {
            events.toUser(other, "CALL_STARTED", Map.of("groupId", groupId.toString(), "callerName", name));
        }
    }

    @Scheduled(fixedDelay = 3000)
    public void endEmptyCalls() {
        for (UUID groupId : calls.keySet()) {
            Set<String> people;
            try {
                people = rooms.peopleIn(groupId);
            } catch (RuntimeException e) {
                log.warn("Could not ask LiveKit about the call in circle {}: {}", groupId, e.getMessage());
                continue;
            }
            endIfEmpty(groupId, people, Instant.now());
        }
    }

    void endIfEmpty(UUID groupId, Set<String> people, Instant now) {
        Call[] ended = new Call[1];
        calls.computeIfPresent(groupId, (id, call) -> {
            call.connecting.entrySet().removeIf(entry -> people.contains(entry.getKey())
                    || entry.getValue().plus(TIME_TO_CONNECT).isBefore(now));
            if (!people.isEmpty() || !call.connecting.isEmpty()) {
                return call;
            }
            ended[0] = call;
            return null;
        });
        if (ended[0] == null) {
            return;
        }
        events.toCircle(groupId, "CALL_ENDED", ended[0].startedBy, ended[0].startedByName);
        for (UUID other : ended[0].others) {
            events.toUser(other, "CALL_ENDED", Map.of("groupId", groupId.toString()));
        }
    }
}
