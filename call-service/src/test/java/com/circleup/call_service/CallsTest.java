package com.circleup.call_service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CallsTest {

    private static final UUID CIRCLE = UUID.randomUUID();
    private static final UUID ASHA = UUID.randomUUID();
    private static final UUID RAVI = UUID.randomUUID();
    private static final Map<String, String> THE_CIRCLE = Map.of("groupId", CIRCLE.toString());

    private final GroupMembershipClient groups = mock(GroupMembershipClient.class);
    private final CallEvents events = mock(CallEvents.class);
    private final Calls calls = new Calls(groups, mock(LiveKitRooms.class), events);

    @BeforeEach
    void ashaCalls() {
        when(groups.members(eq(CIRCLE), any())).thenReturn(List.of(ASHA, RAVI));
        calls.joining(CIRCLE, ASHA, "Asha", "token");
    }

    @Test
    void theFirstPersonRingsTheOthersAndLaterOnesDoNot() {
        calls.joining(CIRCLE, RAVI, "Ravi", "token");

        verify(events, times(1)).toCircle(CIRCLE, "CALL_STARTED", ASHA, "Asha", List.of(RAVI));
        verify(events).toUser(RAVI, "CALL_STARTED", Map.of("groupId", CIRCLE.toString(), "callerName", "Asha"));
        verify(events, never()).toUser(eq(ASHA), any(), any());
        verify(events).toUser(RAVI, "CALL_JOINED", THE_CIRCLE);
    }

    @Test
    void theCallEndsWhenTheLastPersonLeaves() {
        calls.endIfEmpty(CIRCLE, Set.of(ASHA.toString()), Instant.now());
        verify(events, never()).toCircle(any(), eq("CALL_ENDED"), any(), any());

        calls.endIfEmpty(CIRCLE, Set.of(), Instant.now());
        calls.endIfEmpty(CIRCLE, Set.of(), Instant.now());
        verify(events, times(1)).toCircle(CIRCLE, "CALL_ENDED", ASHA, "Asha");
        verify(events, times(1)).toUser(RAVI, "CALL_ENDED", THE_CIRCLE);
    }

    @Test
    void anEmptyRoomIsKeptWhileSomeoneIsStillConnecting() {
        calls.endIfEmpty(CIRCLE, Set.of(), Instant.now());
        verify(events, never()).toCircle(any(), eq("CALL_ENDED"), any(), any());

        calls.endIfEmpty(CIRCLE, Set.of(), Instant.now().plus(Calls.TIME_TO_CONNECT).plusSeconds(1));
        verify(events).toCircle(CIRCLE, "CALL_ENDED", ASHA, "Asha");
    }
}
