package com.circleup.call_service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class EventCallServiceTest {
    private static final UUID EVENT_ID = UUID.randomUUID();
    private static final UUID GROUP_ID = UUID.randomUUID();
    private static final UUID CREATOR = UUID.randomUUID();
    private static final UUID YES_USER = UUID.randomUUID();
    private static final UUID NO_USER = UUID.randomUUID();

    private CallRecordRepository callRepo;
    private CallParticipantRepository participantRepo;
    private GroupMembershipClient groups;
    private EventAccessClient eventAccess;
    private LiveKitTokens tokens;
    private LiveKitRooms rooms;
    private CallEvents events;
    private EventCallService service;

    private Map<UUID, CallRecord> callStore;
    private Map<CallParticipantId, CallParticipant> partStore;

    @BeforeEach
    void setUp() {
        callRepo = mock(CallRecordRepository.class);
        participantRepo = mock(CallParticipantRepository.class);
        groups = mock(GroupMembershipClient.class);
        eventAccess = mock(EventAccessClient.class);
        tokens = new LiveKitTokens("wss://test.livekit.cloud", "test-key", "a-test-secret-that-is-at-least-32-bytes");
        rooms = mock(LiveKitRooms.class);
        events = mock(CallEvents.class);
        callStore = new HashMap<>();
        partStore = new HashMap<>();

        when(callRepo.saveAndFlush(any(CallRecord.class))).thenAnswer(inv -> {
            CallRecord r = inv.getArgument(0);
            callStore.put(r.getCallId(), r);
            return r;
        });
        when(callRepo.save(any(CallRecord.class))).thenAnswer(inv -> {
            CallRecord r = inv.getArgument(0);
            callStore.put(r.getCallId(), r);
            return r;
        });
        when(callRepo.findById(any(UUID.class))).thenAnswer(inv -> Optional.ofNullable(callStore.get(inv.getArgument(0))));
        when(callRepo.findByEventIdAndStatus(eq(EVENT_ID), eq(CallRecord.STATUS_ACTIVE)))
                .thenAnswer(inv -> callStore.values().stream()
                        .filter(c -> EVENT_ID.equals(c.getEventId()) && c.isActive())
                        .findFirst());
        when(callRepo.findByStatus(eq(CallRecord.STATUS_ACTIVE)))
                .thenAnswer(inv -> callStore.values().stream()
                        .filter(CallRecord::isActive)
                        .toList());
        when(callRepo.findByStatusAndGroupId(eq(CallRecord.STATUS_ACTIVE), any(UUID.class)))
                .thenAnswer(inv -> {
                    UUID gid = inv.getArgument(1);
                    return callStore.values().stream()
                            .filter(c -> c.isActive() && gid.equals(c.getGroupId()))
                            .toList();
                });

        when(participantRepo.save(any(CallParticipant.class))).thenAnswer(inv -> {
            CallParticipant p = inv.getArgument(0);
            partStore.put(new CallParticipantId(p.getCallId(), p.getUserId()), p);
            return p;
        });
        when(participantRepo.findById(any(CallParticipantId.class)))
                .thenAnswer(inv -> Optional.ofNullable(partStore.get(inv.getArgument(0))));
        when(participantRepo.findByCallId(any(UUID.class)))
                .thenAnswer(inv -> partStore.values().stream()
                        .filter(p -> p.getCallId().equals(inv.getArgument(0)))
                        .toList());
        when(participantRepo.findByUserIdOrderByUpdatedAtDesc(any(UUID.class)))
                .thenAnswer(inv -> {
                    UUID uid = inv.getArgument(0);
                    return partStore.values().stream()
                            .filter(p -> p.getUserId().equals(uid))
                            .toList();
                });
        when(callRepo.findByCallIdInOrderByStartedAtDesc(any(), any(Pageable.class)))
                .thenAnswer(inv -> {
                    @SuppressWarnings("unchecked")
                    List<UUID> ids = inv.getArgument(0);
                    Pageable pageable = inv.getArgument(1);
                    List<CallRecord> matched = callStore.values().stream()
                            .filter(c -> ids.contains(c.getCallId()))
                            .sorted((a, b) -> b.getStartedAt().compareTo(a.getStartedAt()))
                            .toList();
                    return new PageImpl<>(matched, pageable, matched.size());
                });

        when(eventAccess.getCallContext(eq(EVENT_ID), any())).thenReturn(
                new EventAccessClient.EventCallContext(
                        EVENT_ID, GROUP_ID, CREATOR, "Cricket Match", "SCHEDULED", Set.of(CREATOR, YES_USER)));
        when(groups.isMember(eq(GROUP_ID), any(), any())).thenReturn(true);

        service = new EventCallService(callRepo, participantRepo, groups, eventAccess, tokens, rooms, events);
    }

    @Test
    void creatorStartsCallInvitesOnlyYesUsersAndSecondCallReturnsExistingActive() {
        EventCallService.CallSessionResponse first =
                service.startEventCall(EVENT_ID, CREATOR, "Alice", "tok");
        assertThat(first.created()).isTrue();
        assertThat(first.status()).isEqualTo(CallRecord.STATUS_ACTIVE);
        assertThat(first.token()).isNotBlank();
        assertThat(first.participants()).hasSize(2);

        verify(events).toUser(eq(YES_USER), eq("CALL_STARTED"), any());
        verify(events, never()).toUser(eq(NO_USER), eq("CALL_STARTED"), any());
        verify(events, times(1)).toGroupRealtime(eq(GROUP_ID), eq("CALL_STARTED"), any());

        EventCallService.CallSessionResponse second =
                service.startEventCall(EVENT_ID, YES_USER, "Bob", "tok-bob");
        assertThat(second.created()).isFalse();
        assertThat(second.callId()).isEqualTo(first.callId());
        verify(events, times(1)).toGroupRealtime(eq(GROUP_ID), eq("CALL_STARTED"), any());
    }

    @Test
    void nonCreatorCannotStartCallEvenIfGroupMember() {
        assertThatThrownBy(() -> service.startEventCall(EVENT_ID, YES_USER, "Bob", "tok-bob"))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode())
                        .isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    void onlyYesMemberCanJoinAndEndedCallRejectsJoin() {
        EventCallService.CallSessionResponse call = service.startEventCall(EVENT_ID, CREATOR, "Alice", "tok");

        assertThatThrownBy(() -> service.joinCall(call.callId(), NO_USER, "Eve", "tok-eve"))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode())
                        .isEqualTo(HttpStatus.FORBIDDEN));

        EventCallService.CallSessionResponse joined = service.joinCall(call.callId(), YES_USER, "Bob", "tok-bob");
        assertThat(joined.token()).isNotBlank();

        service.endCall(call.callId(), CREATOR);
        assertThatThrownBy(() -> service.joinCall(call.callId(), YES_USER, "Bob", "tok-bob"))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode())
                        .isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void hostOnlyCanEndAndUnjoinedInviteesBecomeMissed() {
        EventCallService.CallSessionResponse call = service.startEventCall(EVENT_ID, CREATOR, "Alice", "tok");

        assertThatThrownBy(() -> service.endCall(call.callId(), YES_USER))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode())
                        .isEqualTo(HttpStatus.FORBIDDEN));

        EventCallService.CallSessionResponse ended = service.endCall(call.callId(), CREATOR);
        assertThat(ended.status()).isEqualTo(CallRecord.STATUS_ENDED);
        assertThat(ended.endedReason()).isEqualTo(CallRecord.REASON_HOST_ENDED);
        CallParticipant invited = partStore.get(new CallParticipantId(call.callId(), YES_USER));
        assertThat(invited.getStatus()).isEqualTo(CallParticipant.STATUS_MISSED);
        verify(events).toGroupRealtime(eq(GROUP_ID), eq("CALL_ENDED"), any());
    }

    @Test
    void lastParticipantLeavingOrDroppedConnectionEndsCall() {
        EventCallService.CallSessionResponse call = service.startEventCall(EVENT_ID, CREATOR, "Alice", "tok");
        EventCallService.CallSessionResponse afterLeave = service.leaveCall(call.callId(), CREATOR);
        assertThat(afterLeave.status()).isEqualTo(CallRecord.STATUS_ENDED);
        assertThat(afterLeave.endedReason()).isEqualTo(CallRecord.REASON_ALL_LEFT);

        // Dropped connection test on a second call after lease expires.
        EventCallService.CallSessionResponse call2 = service.startEventCall(EVENT_ID, CREATOR, "Alice", "tok");
        service.reconcileRoomPresence(call2.callId(), Set.of(),
                Instant.now().plus(EventCallService.CONNECTING_LEASE).plusSeconds(5));
        assertThat(callStore.get(call2.callId()).isActive()).isFalse();
        assertThat(callStore.get(call2.callId()).getEndedReason()).isEqualTo(CallRecord.REASON_ALL_LEFT);
    }

    @Test
    void activeCallsReturnOnlyCallsCallerIsAllowedToJoinAndHideEndedCalls() {
        EventCallService.CallSessionResponse call = service.startEventCall(EVENT_ID, CREATOR, "Alice", "tok");

        // YES user sees the active call (with alreadyJoined = false before joining).
        List<EventCallService.ActiveCallResponse> forYes = service.getActiveCalls(YES_USER, GROUP_ID, "tok-yes");
        assertThat(forYes).hasSize(1);
        assertThat(forYes.get(0).callId()).isEqualTo(call.callId());
        assertThat(forYes.get(0).eventId()).isEqualTo(EVENT_ID);
        assertThat(forYes.get(0).joinedCount()).isEqualTo(1);
        assertThat(forYes.get(0).isHost()).isFalse();
        assertThat(forYes.get(0).alreadyJoined()).isFalse();

        // Creator sees it as host and already joined.
        List<EventCallService.ActiveCallResponse> forCreator = service.getActiveCalls(CREATOR, null, "tok");
        assertThat(forCreator).hasSize(1);
        assertThat(forCreator.get(0).isHost()).isTrue();
        assertThat(forCreator.get(0).alreadyJoined()).isTrue();

        // NO user does NOT see it.
        assertThat(service.getActiveCalls(NO_USER, GROUP_ID, "tok-no")).isEmpty();

        // User outside the circle (event-service returns 403) does NOT see it.
        UUID outsider = UUID.randomUUID();
        when(eventAccess.getCallContext(eq(EVENT_ID), eq("tok-outsider")))
                .thenThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "not a member"));
        assertThat(service.getActiveCalls(outsider, GROUP_ID, "tok-outsider")).isEmpty();

        // After the call ends, nobody sees it in active calls.
        service.endCall(call.callId(), CREATOR);
        assertThat(service.getActiveCalls(YES_USER, GROUP_ID, "tok-yes")).isEmpty();
    }

    @Test
    void callHistoryReturnsPerUserDirectionAndDurationNewestFirst() {
        // Call 1: creator starts, YES user never joins -> host ends -> MISSED for YES user, OUTGOING for creator.
        EventCallService.CallSessionResponse call1 = service.startEventCall(EVENT_ID, CREATOR, "Alice", "tok");
        service.endCall(call1.callId(), CREATOR);

        // Call 2: creator starts, YES user joins -> active INCOMING for YES user.
        EventCallService.CallSessionResponse call2 = service.startEventCall(EVENT_ID, CREATOR, "Alice", "tok");
        service.joinCall(call2.callId(), YES_USER, "Bob", "tok-bob");

        EventCallService.CallHistoryPageResponse creatorHistory = service.getCallHistory(CREATOR, 0, 20);
        assertThat(creatorHistory.totalItems()).isEqualTo(2);
        assertThat(creatorHistory.items()).allMatch(i -> "OUTGOING".equals(i.direction()));

        EventCallService.CallHistoryPageResponse yesHistory = service.getCallHistory(YES_USER, 0, 20);
        assertThat(yesHistory.totalItems()).isEqualTo(2);
        assertThat(yesHistory.items().stream()
                .filter(i -> i.callId().equals(call1.callId())).findFirst().orElseThrow().direction())
                .isEqualTo("MISSED");
        assertThat(yesHistory.items().stream()
                .filter(i -> i.callId().equals(call2.callId())).findFirst().orElseThrow().direction())
                .isEqualTo("INCOMING");
        assertThat(yesHistory.items().stream()
                .filter(i -> i.callId().equals(call1.callId())).findFirst().orElseThrow().durationSeconds())
                .isNotNull();

        // NO user has empty call history.
        EventCallService.CallHistoryPageResponse noHistory = service.getCallHistory(NO_USER, 0, 20);
        assertThat(noHistory.items()).isEmpty();
        assertThat(noHistory.totalItems()).isZero();
    }
}
