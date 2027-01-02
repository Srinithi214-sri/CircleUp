package com.circleup.call_service;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import jakarta.persistence.EntityManager;

// Every change to a call, each in one short transaction. Nothing here talks to another service, so no database
// connection is ever held while waiting for one. CallService does the talking, before or after.
//
// Each method first locks the call's row. So when the host ends a call at the very moment the last person leaves,
// one of them waits for the other and then sees that the call is already over: it never ends twice.
@Component
public class CallStore {

    /** How long someone who asked to join may take to appear in the room. */
    static final Duration TIME_TO_CONNECT = Duration.ofSeconds(20);

    /** A call that just ended, and who has to be told. */
    public record Ended(CallRecord call, List<UUID> invited) {
    }

    /** What comparing a call with its LiveKit room led to. */
    public record Checked(Optional<Ended> ended, List<UUID> notAllowedInRoom) {
    }

    private final CallRecordRepository calls;
    private final CallParticipantRepository participants;
    private final EntityManager entityManager;
    private final JdbcTemplate jdbc;

    public CallStore(CallRecordRepository calls, CallParticipantRepository participants,
                     EntityManager entityManager, JdbcTemplate jdbc) {
        this.calls = calls;
        this.participants = participants;
        this.entityManager = entityManager;
        this.jdbc = jdbc;
    }

    /**
     * Saves a new call with its host already joining. False when the event or circle has an active call: the
     * unique indexes in the database decide, so two people starting one at the same moment can't both succeed.
     */
    @Transactional
    public boolean start(CallRecord call, Collection<UUID> invited, Collection<UUID> audience) {
        // "on conflict do nothing" instead of catching an error: after an error Postgres refuses to do
        // anything else in the same transaction
        int inserted = jdbc.update("""
                insert into calls (call_id, event_id, group_id, event_title, host_user_id, host_name, room_name,
                                   status, started_at, updated_at, room_open)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, true)
                on conflict do nothing
                """, call.getCallId(), call.getEventId(), call.getGroupId(), call.getEventTitle(), call.getHostUserId(),
                call.getHostName(), call.getRoomName(), call.getStatus(),
                call.getStartedAt().atOffset(ZoneOffset.UTC), call.getStartedAt().atOffset(ZoneOffset.UTC));
        if (inserted == 0) {
            return false;
        }
        Instant now = call.getStartedAt();
        CallParticipant host = CallParticipant.hostJoined(call.getCallId(), call.getHostUserId(), now);
        host.connecting(now.plus(TIME_TO_CONNECT));
        entityManager.persist(host);
        for (UUID userId : Set.copyOf(invited)) {
            if (!userId.equals(call.getHostUserId())) {
                entityManager.persist(CallParticipant.invited(call.getCallId(), userId, now));
            }
        }
        jdbc.batchUpdate("insert into call_audience (call_id, user_id) values (?, ?) on conflict do nothing",
                audience.stream().map(userId -> new Object[] {call.getCallId(), userId}).toList());
        return true;
    }

    /** Empty when the call has ended in the meantime. */
    @Transactional
    public Optional<CallRecord> join(UUID callId, UUID userId, Instant now) {
        Optional<CallRecord> active = lockActive(callId);
        active.ifPresent(call -> {
            CallParticipant participant = participants.findById(new CallParticipantId(callId, userId))
                    .orElseGet(() -> CallParticipant.invited(callId, userId, now));
            participant.markJoined(now);
            participant.connecting(now.plus(TIME_TO_CONNECT));
            participants.save(participant);
        });
        return active;
    }

    @Transactional
    public void leave(UUID callId, UUID userId, Instant now) {
        if (lockActive(callId).isPresent()) {
            participants.findById(new CallParticipantId(callId, userId)).ifPresent(p -> p.markLeft(now));
        }
    }

    /** Empty when it had already ended. */
    @Transactional
    public Optional<Ended> end(UUID callId, String reason, Instant now) {
        return lockActive(callId).map(call -> finish(call, reason, now));
    }

    /**
     * Compares the call with who LiveKit says is in the room, and ends it when nobody is. A browser that is
     * closed or loses its connection can't tell us it left, but LiveKit notices.
     */
    @Transactional
    public Checked checkPresence(UUID callId, Set<String> peopleInRoom, Instant now) {
        CallRecord call = lockActive(callId).orElse(null);
        if (call == null) {
            return new Checked(Optional.empty(), List.of());
        }
        List<UUID> notAllowed = new ArrayList<>();
        boolean someoneConnecting = false;
        int allowedInRoom = peopleInRoom.size();
        for (CallParticipant p : participants.findByCallId(callId)) {
            boolean inRoom = peopleInRoom.contains(p.getUserId().toString());
            if (inRoom && p.isRemoved()) {
                notAllowed.add(p.getUserId());
                allowedInRoom--;
            } else if (inRoom) {
                // Also someone who "left" in one tab while another tab is still in the call
                p.seenInRoom(now);
            } else if (p.isConnecting(now)) {
                someoneConnecting = true;
            } else if (p.isJoined()) {
                p.markLeft(now);
            }
        }
        if (allowedInRoom > 0 || someoneConnecting) {
            return new Checked(Optional.empty(), notAllowed);
        }
        return new Checked(Optional.of(finish(call, CallRecord.REASON_ALL_LEFT, now)), notAllowed);
    }

    /** Someone is no longer in the circle. Returns its active calls, whose rooms they must be taken out of. */
    @Transactional
    public List<CallRecord> removeFromCircle(UUID groupId, UUID userId, Instant now) {
        List<CallRecord> active = new ArrayList<>();
        for (CallRecord found : calls.findByStatusAndGroupId(CallRecord.STATUS_ACTIVE, groupId)) {
            lockActive(found.getCallId()).ifPresent(call -> {
                participants.findById(new CallParticipantId(call.getCallId(), userId)).ifPresent(p -> p.remove(now));
                jdbc.update("delete from call_audience where call_id = ? and user_id = ?", call.getCallId(), userId);
                active.add(call);
            });
        }
        return active;
    }

    /** Someone new in the circle can see and join the calls going on in it. */
    @Transactional
    public void addToCircle(UUID groupId, UUID userId) {
        jdbc.update("""
                insert into call_audience (call_id, user_id)
                select call_id, ? from calls where group_id = ? and status = 'ACTIVE'
                on conflict do nothing
                """, userId, groupId);
    }

    /** The circle is gone, and so is its call history. Calls still going on are ended first (see roomClosed). */
    @Transactional
    public List<Ended> deleteCircle(UUID groupId, Instant now) {
        List<Ended> ended = new ArrayList<>();
        for (CallRecord found : calls.findByStatusAndGroupId(CallRecord.STATUS_ACTIVE, groupId)) {
            lockActive(found.getCallId()).ifPresent(call -> ended.add(finish(call, CallRecord.REASON_CIRCLE_DELETED, now)));
        }
        entityManager.flush();
        jdbc.update("update calls set ended_reason = ? where group_id = ? and room_open", CallRecord.REASON_CIRCLE_DELETED,
                groupId);
        jdbc.update("delete from calls where group_id = ? and not room_open", groupId);
        return ended;
    }

    /** The room is gone for good. A deleted circle's call was only kept until this moment. */
    @Transactional
    public void roomClosed(UUID callId) {
        jdbc.update("delete from calls where call_id = ? and status = 'ENDED' and ended_reason = ?", callId,
                CallRecord.REASON_CIRCLE_DELETED);
        jdbc.update("update calls set room_open = false where call_id = ? and status = 'ENDED'", callId);
    }

    // refresh: the call may have been read earlier in this transaction, before we had to wait for the lock
    private Optional<CallRecord> lockActive(UUID callId) {
        return calls.findForUpdate(callId).map(call -> {
            entityManager.refresh(call);
            return call;
        }).filter(CallRecord::isActive);
    }

    private Ended finish(CallRecord call, String reason, Instant now) {
        call.end(reason, now);
        List<UUID> invited = new ArrayList<>();
        for (CallParticipant p : participants.findByCallId(call.getCallId())) {
            p.markMissedIfNeverJoined(now);
            if (p.isInvited()) {
                invited.add(p.getUserId());
            }
        }
        jdbc.update("delete from call_audience where call_id = ?", call.getCallId());
        return new Ended(call, invited);
    }
}
