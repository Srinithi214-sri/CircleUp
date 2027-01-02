package com.circleup.call_service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class CallServiceTest extends IntegrationTest {

    private CallService.CallSessionResponse joinCircle(UUID user) {
        return callService.joinCircleCall(group, user, "Asha", BEARER);
    }

    private CallMonitor monitor() {
        return new CallMonitor(calls, callService, store, rooms);
    }

    // ---------- circle calls ----------

    @Test
    void theFirstToJoinStartsTheCallAndRingsTheOthers() {
        CallService.CallSessionResponse started = joinCircle(asha);
        CallService.CallSessionResponse joined = joinCircle(ravi);

        assertThat(started.created()).isTrue();
        assertThat(joined.created()).isFalse();
        assertThat(joined.callId()).isEqualTo(started.callId());
        assertThat(joined.token()).isNotBlank();
        verify(events).callStarted(any(), argThat(to -> Set.copyOf(to).equals(Set.of(ravi, meera))));
        verify(events).toUser(eq(ravi), eq("CALL_STARTED"), any());
        verify(events).toUser(eq(meera), eq("CALL_STARTED"), any());
        verify(events, never()).toUser(eq(asha), any(), any());
        verify(events).toUser(eq(ravi), eq("CALL_JOINED"), any());
    }

    @Test
    void theCallStartsWithoutRingingWhenTheMembersCannotBeRead() {
        when(groups.members(eq(group), any())).thenThrow(new IllegalStateException("group-service is down"));

        UUID callId = joinCircle(asha).callId();

        assertThat(callService.getActiveCalls(asha, null, BEARER)).singleElement()
                .satisfies(c -> assertThat(c.callId()).isEqualTo(callId));
    }

    @Test
    void aCallNobodyIsInAnyMoreEndsOnce() {
        UUID callId = joinCircle(asha).callId();

        monitor().checkActiveCalls(); // Asha is still connecting
        assertThat(call(callId).isActive()).isTrue();

        timeToConnectIsOver();
        monitor().checkActiveCalls();
        monitor().checkActiveCalls();

        assertThat(call(callId).getEndedReason()).isEqualTo("ALL_LEFT");
        assertThat(statusOf(callId, asha)).isEqualTo("LEFT");
        assertThat(statusOf(callId, ravi)).isEqualTo("MISSED");
        verify(events, times(1)).callEnded(any());
        verify(events, times(1)).toUser(eq(ravi), eq("CALL_ENDED"), any());
        verify(rooms).close(call(callId).getRoomName());
    }

    @Test
    void aCallGoesOnWhileSomeoneIsInTheRoomOrLiveKitDoesNotAnswer() {
        UUID callId = joinCircle(asha).callId();
        timeToConnectIsOver();

        inRoom(asha);
        monitor().checkActiveCalls();
        assertThat(call(callId).isActive()).isTrue();

        when(rooms.peopleIn(anyString())).thenThrow(new IllegalStateException("LiveKit is down"));
        monitor().checkActiveCalls();
        assertThat(call(callId).isActive()).isTrue();
    }

    @Test
    void everyCallHasItsOwnRoomSoAnOldTokenOpensNothing() {
        CallService.CallSessionResponse first = joinCircle(asha);
        callService.leaveCall(first.callId(), asha);

        assertThat(call(first.callId()).isActive()).isFalse();
        assertThat(joinCircle(asha).roomName()).isNotEqualTo(first.roomName());
    }

    @Test
    void aCirclesCallCannotBeEndedByOnePerson() {
        UUID callId = joinCircle(asha).callId();
        assertStatus(HttpStatus.FORBIDDEN, () -> callService.endCall(callId, asha));
    }

    @Test
    void outsidersCannotJoinLeaveOrSeeACall() {
        UUID callId = joinCircle(asha).callId();
        UUID outsider = UUID.randomUUID();

        assertStatus(HttpStatus.FORBIDDEN, () -> joinCircle(outsider));
        assertStatus(HttpStatus.FORBIDDEN, () -> callService.joinCall(callId, outsider, "X", BEARER));
        assertStatus(HttpStatus.NOT_FOUND, () -> callService.leaveCall(callId, outsider));
        assertStatus(HttpStatus.NOT_FOUND, () -> callService.endCall(callId, outsider));
        assertThat(callService.getActiveCalls(outsider, group, BEARER)).isEmpty();
        assertThat(callService.getActiveCalls(outsider, null, BEARER)).isEmpty();
    }

    // ---------- leaving the circle ----------

    @Test
    void someoneRemovedFromTheCircleIsTakenOutAndStaysOut() {
        UUID callId = joinCircle(asha).callId();
        joinCircle(ravi);
        inRoom(asha, ravi);
        monitor().checkActiveCalls();
        String room = call(callId).getRoomName();

        callService.memberRemoved(group, ravi);
        verify(rooms).remove(room, ravi);
        assertThat(statusOf(callId, ravi)).isEqualTo("LEFT");
        assertThat(callService.getActiveCalls(ravi, null, BEARER)).isEmpty();

        // He came back with the token he already had
        monitor().checkActiveCalls();
        verify(rooms, times(2)).remove(room, ravi);
        assertThat(call(callId).isActive()).isTrue();

        // The only one left does not count as someone being in the call
        inRoom(ravi);
        callService.checkRoom(call(callId));
        assertThat(call(callId).isActive()).isFalse();
    }

    @Test
    void someoneNewInTheCircleSeesTheCallGoingOn() {
        UUID callId = joinCircle(asha).callId();
        UUID newcomer = UUID.randomUUID();

        callService.memberAdded(group, newcomer);

        assertThat(callService.getActiveCalls(newcomer, null, BEARER)).extracting(c -> c.callId()).containsExactly(callId);
    }

    @Test
    void deletingTheCircleEndsItsCallsAndDeletesTheirHistory() {
        UUID old = joinCircle(asha).callId();
        callService.leaveCall(old, asha);
        store.roomClosed(old);
        UUID current = joinCircle(asha).callId();

        callService.circleDeleted(group);

        verify(rooms).close(call(current).getRoomName());
        assertThat(calls.findById(old)).isEmpty();
        assertThat(callService.getCallHistory(asha, 0, 20).items()).isEmpty();

        // Kept until the last tokens for its room are too old to use
        monitor().closeRoomsOfEndedCalls();
        assertThat(calls.findById(current)).isPresent();
        jdbc.update("update calls set ended_at = now() - interval '10 minutes'");
        monitor().closeRoomsOfEndedCalls();
        assertThat(calls.findById(current)).isEmpty();
    }

    // ---------- event calls ----------

    @Test
    void onlyTheEventsCreatorStartsItsCallAndOnlyYesPeopleJoin() {
        eventWithYesFrom(ravi);

        assertStatus(HttpStatus.FORBIDDEN, () -> callService.startEventCall(event, ravi, "Ravi", BEARER));
        UUID callId = callService.startEventCall(event, asha, "Asha", BEARER).callId();

        // With the people to ring: without them notification-service sends no pop-ups
        verify(events).callStarted(any(), eq(List.of(ravi)));
        assertThat(callService.startEventCall(event, ravi, "Ravi", BEARER).callId()).isEqualTo(callId);
        assertStatus(HttpStatus.FORBIDDEN, () -> callService.joinCall(callId, meera, "Meera", BEARER));
        assertThat(callService.getActiveCalls(meera, null, BEARER)).isEmpty();

        eventWithYesFrom(ravi, meera); // Changed her mind during the call
        assertThat(callService.getActiveCalls(meera, null, BEARER)).hasSize(1);
        assertThat(callService.joinCall(callId, meera, "Meera", BEARER).token()).isNotBlank();
    }

    @Test
    void theHostEndsAnEventCallForEveryone() {
        eventWithYesFrom(ravi);
        UUID callId = callService.startEventCall(event, asha, "Asha", BEARER).callId();
        callService.joinCall(callId, ravi, "Ravi", BEARER);

        assertStatus(HttpStatus.FORBIDDEN, () -> callService.endCall(callId, ravi));
        assertThat(callService.endCall(callId, asha).endedReason()).isEqualTo("HOST_ENDED");
        callService.endCall(callId, asha);

        verify(rooms, times(1)).close(call(callId).getRoomName());
        verify(events, times(1)).callEnded(any());
        assertStatus(HttpStatus.CONFLICT, () -> callService.joinCall(callId, ravi, "Ravi", BEARER));
    }

    @Test
    void aRoomThatCouldNotBeClosedIsClosedLater() {
        eventWithYesFrom();
        UUID callId = callService.startEventCall(event, asha, "Asha", BEARER).callId();
        doThrow(new IllegalStateException("LiveKit is down")).when(rooms).close(anyString());

        assertThat(callService.endCall(callId, asha).status()).isEqualTo("ENDED");
        monitor().closeRoomsOfEndedCalls();
        assertThat(calls.findEndedWithOpenRoom()).hasSize(1);

        doNothing().when(rooms).close(anyString());
        jdbc.update("update calls set ended_at = now() - interval '10 minutes'");
        monitor().closeRoomsOfEndedCalls();
        assertThat(calls.findEndedWithOpenRoom()).isEmpty();
    }

    @Test
    void oneEventThatCannotBeCheckedDoesNotHideTheOtherCalls() {
        eventWithYesFrom(ravi);
        callService.startEventCall(event, asha, "Asha", BEARER);
        UUID circleCall = joinCircle(asha).callId();
        when(eventAccess.getCallContext(eq(event), any()))
                .thenThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "event-service is down"));

        assertThat(callService.getActiveCalls(ravi, null, BEARER)).extracting(c -> c.callId()).containsExactly(circleCall);
    }

    @Test
    void theActiveListAsksNothingAboutOtherPeoplesCalls() {
        eventWithYesFrom(ravi);
        callService.startEventCall(event, asha, "Asha", BEARER);
        clearInvocations(eventAccess);

        assertThat(callService.getActiveCalls(UUID.randomUUID(), null, BEARER)).isEmpty();
        verifyNoInteractions(eventAccess);
    }

    // ---------- history ----------

    @Test
    void historyHasBothKindsNewestFirstInPages() {
        eventWithYesFrom(ravi);
        UUID first = joinCircle(asha).callId();
        callService.leaveCall(first, asha);
        UUID second = callService.startEventCall(event, asha, "Asha", BEARER).callId();

        CallService.CallHistoryPageResponse page = callService.getCallHistory(ravi, 0, 1);
        assertThat(page.items()).extracting(c -> c.callId()).containsExactly(second);
        assertThat(page.totalItems()).isEqualTo(2);
        assertThat(page.hasMore()).isTrue();

        CallService.CallHistoryItemResponse missed = callService.getCallHistory(ravi, 1, 1).items().getFirst();
        assertThat(missed.callId()).isEqualTo(first);
        assertThat(missed.direction()).isEqualTo("MISSED");
        assertThat(missed.eventId()).isNull();
        assertThat(callService.getCallHistory(asha, 1, 1).items().getFirst().direction()).isEqualTo("OUTGOING");
    }

    // ---------- at the same moment ----------

    @RepeatedTest(5)
    void startingAtTheSameMomentGivesOneCall() throws Exception {
        List<UUID> people = List.of(asha, ravi, meera);
        List<Callable<CallService.CallSessionResponse>> joins = new ArrayList<>();
        for (int i = 0; i < 9; i++) {
            UUID person = people.get(i % 3);
            joins.add(() -> joinCircle(person));
        }

        List<CallService.CallSessionResponse> answers = atOnce(joins);

        assertThat(answers).extracting(CallService.CallSessionResponse::callId).containsOnly(answers.getFirst().callId());
        assertThat(answers).filteredOn(CallService.CallSessionResponse::created).hasSize(1);
        verify(events, times(1)).callStarted(any(), any());
    }

    @RepeatedTest(5)
    void endingAtTheSameMomentTellsEveryoneOnce() throws Exception {
        eventWithYesFrom(ravi);
        UUID callId = callService.startEventCall(event, asha, "Asha", BEARER).callId();
        callService.joinCall(callId, ravi, "Ravi", BEARER);

        List<Callable<CallService.CallSessionResponse>> all = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            all.add(() -> callService.endCall(callId, asha));
            all.add(() -> callService.leaveCall(callId, ravi));
        }
        atOnce(all);

        assertThat(call(callId).isActive()).isFalse();
        verify(events, times(1)).callEnded(any());
        verify(rooms, times(1)).close(anyString());
    }

    private static <T> List<T> atOnce(List<Callable<T>> tasks) throws Exception {
        CountDownLatch go = new CountDownLatch(1);
        try (ExecutorService threads = Executors.newFixedThreadPool(tasks.size())) {
            List<Future<T>> running = tasks.stream().map(task -> threads.submit(() -> {
                go.await();
                return task.call();
            })).toList();
            go.countDown();
            List<T> results = new ArrayList<>();
            for (Future<T> future : running) {
                results.add(future.get());
            }
            return results;
        }
    }

    private static void assertStatus(HttpStatus status, ThrowingCallable action) {
        assertThatThrownBy(action).isInstanceOfSatisfying(ResponseStatusException.class,
                e -> assertThat(e.getStatusCode()).isEqualTo(status));
    }
}
