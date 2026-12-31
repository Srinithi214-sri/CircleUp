package com.circleup.call_service;

import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Two kinds of calls:
 *   circle calls  any member starts one by joining, which rings everyone else; it ends when everybody has left
 *   event calls   only the event's creator starts one, members who RSVP'd YES can join, and the host can end it
 *
 * Asks the other services who may do what, lets CallStore save the change, and only then tells everybody.
 * That order matters: nobody hears about something that was not saved in the end.
 */
@Service
public class CallService {
    private static final Logger log = LoggerFactory.getLogger(CallService.class);

    public record ParticipantSummary(UUID userId, boolean invited, String status, Instant joinedAt, Instant leftAt) {
        static ParticipantSummary from(CallParticipant p) {
            return new ParticipantSummary(p.getUserId(), p.isInvited(), p.getStatus(), p.getJoinedAt(), p.getLeftAt());
        }
    }

    public record CallHistoryItemResponse(
            UUID callId,
            UUID eventId,
            UUID groupId,
            String eventTitle,
            UUID hostUserId,
            String hostName,
            String status,
            String direction,
            String myStatus,
            String endedReason,
            Instant startedAt,
            Instant endedAt,
            Long durationSeconds,
            int joinedCount,
            int invitedCount,
            boolean canJoin,
            List<ParticipantSummary> participants) {
    }

    public record CallHistoryPageResponse(
            List<CallHistoryItemResponse> items,
            int page,
            int size,
            long totalItems,
            int totalPages,
            boolean hasMore) {
    }

    public record ActiveCallResponse(
            UUID callId,
            UUID eventId,
            UUID groupId,
            String eventTitle,
            UUID hostUserId,
            String hostName,
            String status,
            Instant startedAt,
            int joinedCount,
            boolean isHost,
            boolean alreadyJoined) {
    }

    public record CallSessionResponse(
            UUID callId,
            UUID eventId,
            UUID groupId,
            String eventTitle,
            UUID hostUserId,
            String hostName,
            String status,
            String endedReason,
            String roomName,
            String url,
            String token,
            Instant startedAt,
            Instant endedAt,
            boolean created,
            List<ParticipantSummary> participants) {
    }

    private final CallStore store;
    private final CallRecordRepository callRepository;
    private final CallParticipantRepository participantRepository;
    private final GroupMembershipClient groups;
    private final EventAccessClient eventAccess;
    private final LiveKitTokens liveKitTokens;
    private final LiveKitRooms liveKitRooms;
    private final CallEvents events;

    public CallService(CallStore store,
                       CallRecordRepository callRepository,
                       CallParticipantRepository participantRepository,
                       GroupMembershipClient groups,
                       EventAccessClient eventAccess,
                       LiveKitTokens liveKitTokens,
                       LiveKitRooms liveKitRooms,
                       CallEvents events) {
        this.store = store;
        this.callRepository = callRepository;
        this.participantRepository = participantRepository;
        this.groups = groups;
        this.eventAccess = eventAccess;
        this.liveKitTokens = liveKitTokens;
        this.liveKitRooms = liveKitRooms;
        this.events = events;
    }

    // ---------- starting and joining ----------

    /** Joins the circle's call. The first person to do so starts it, and rings everyone else in the circle. */
    public CallSessionResponse joinCircleCall(UUID groupId, UUID userId, String userName, String bearerToken) {
        liveKitTokens.requireSetUp();
        requireMember(groupId, userId, bearerToken);
        return startOrJoin(() -> callRepository.findActiveCircleCall(groupId), userId, userName, () -> {
            CallRecord call = CallRecord.startCircleCall(groupId, userId, userName, Instant.now());
            List<UUID> members = membersOrNobody(groupId, bearerToken);
            Set<UUID> audience = new HashSet<>(members);
            audience.add(userId);
            return new NewCall(call, members, audience);
        });
    }

    /** Starts an event call (event creator only) or joins the already-active call for the event. */
    public CallSessionResponse startEventCall(UUID eventId, UUID userId, String userName, String bearerToken) {
        liveKitTokens.requireSetUp();
        EventAccessClient.EventCallContext ctx = eventAccess.getCallContext(eventId, bearerToken);
        if (!"SCHEDULED".equals(ctx.eventStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Cannot start a call for a " + ctx.eventStatus() + " event");
        }
        requireMember(ctx.groupId(), userId, bearerToken);
        requireYes(ctx, userId);
        return startOrJoin(() -> callRepository.findByEventIdAndStatus(eventId, CallRecord.STATUS_ACTIVE), userId, userName, () -> {
            // Policy: ONLY the event creator may start a call (not group admins).
            if (!ctx.createdByUserId().equals(userId)) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the event creator can start a call");
            }
            CallRecord call = CallRecord.startEventCall(eventId, ctx.groupId(), ctx.title(), userId, userName, Instant.now());
            // Everyone in the circle, because someone may still change their answer to YES during the call
            Set<UUID> audience = new HashSet<>(membersOrNobody(ctx.groupId(), bearerToken));
            audience.addAll(ctx.yesUserIds());
            audience.add(userId);
            return new NewCall(call, ctx.yesUserIds(), audience);
        });
    }

    /** Joins an active call. Members of the circle only; for an event call, only with a YES (or as its creator). */
    public CallSessionResponse joinCall(UUID callId, UUID userId, String userName, String bearerToken) {
        liveKitTokens.requireSetUp();
        CallRecord call = callRepository.findById(callId).orElseThrow(CallService::notFound);
        if (!call.isActive()) {
            throw alreadyEnded();
        }
        requireMember(call.getGroupId(), userId, bearerToken);
        if (call.getEventId() != null) {
            requireYes(eventAccess.getCallContext(call.getEventId(), bearerToken), userId);
        }
        return store.join(callId, userId, Instant.now())
                .map(joined -> joined(joined, userId, userName))
                .orElseThrow(CallService::alreadyEnded);
    }

    private record NewCall(CallRecord call, Collection<UUID> invited, Collection<UUID> audience) {
    }

    private CallSessionResponse startOrJoin(Supplier<Optional<CallRecord>> findActive,
                                            UUID userId, String userName, Supplier<NewCall> newCall) {
        // Again when a call ends just as we join it, or someone else starts one just before we do
        for (int attempt = 0; attempt < 3; attempt++) {
            Optional<CallRecord> active = findActive.get();
            if (active.isPresent()) {
                Optional<CallRecord> joined = store.join(active.get().getCallId(), userId, Instant.now());
                if (joined.isPresent()) {
                    return joined(joined.get(), userId, userName);
                }
            } else {
                NewCall created = newCall.get();
                if (store.start(created.call(), created.invited(), created.audience())) {
                    ring(created.call(), created.invited());
                    return toResponse(created.call(), tokenFor(created.call(), userId, userName), true);
                }
            }
        }
        throw new ResponseStatusException(HttpStatus.CONFLICT, "The call is just starting or ending. Try again.");
    }

    private CallSessionResponse joined(CallRecord call, UUID userId, String userName) {
        // They picked up: stop the ringing in their other tabs and devices
        events.toUser(userId, "CALL_JOINED", payload(call));
        return toResponse(call, tokenFor(call, userId, userName), false);
    }

    private void ring(CallRecord call, Collection<UUID> invited) {
        Map<String, String> payload = payload(call);
        payload.put("callerName", call.getHostName());
        payload.put("hostUserId", call.getHostUserId().toString());
        payload.put("startedAt", call.getStartedAt().toString());
        if (call.getEventTitle() != null) {
            payload.put("eventTitle", call.getEventTitle());
        }
        List<UUID> others = invited.stream().filter(id -> !id.equals(call.getHostUserId())).distinct().toList();

        events.toGroupRealtime(call.getGroupId(), "CALL_STARTED", payload);
        events.callStarted(call, others);
        others.forEach(userId -> events.toUser(userId, "CALL_STARTED", payload));
    }

    // ---------- leaving and ending ----------

    /** Marks the caller as LEFT, and ends the call if nobody is in the room any more. */
    public CallSessionResponse leaveCall(UUID callId, UUID userId) {
        CallRecord call = requireParticipant(callId, userId);
        store.leave(callId, userId, Instant.now());
        checkRoom(call);
        return toResponse(callRepository.findById(callId).orElse(call), null, false);
    }

    /** Ends an active event call for everybody. Host only. */
    public CallSessionResponse endCall(UUID callId, UUID userId) {
        CallRecord call = requireParticipant(callId, userId);
        if (call.getEventId() == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "A circle's call ends when everyone has left");
        }
        if (!call.getHostUserId().equals(userId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the call host can end this call");
        }
        store.end(callId, CallRecord.REASON_HOST_ENDED, Instant.now()).ifPresent(this::announceEnd);
        return toResponse(callRepository.findById(callId).orElse(call), null, false);
    }

    public void memberAdded(UUID groupId, UUID userId) {
        store.addToCircle(groupId, userId);
    }

    /** Someone left the circle or was removed from it: also takes them out of its calls. */
    public void memberRemoved(UUID groupId, UUID userId) {
        for (CallRecord call : store.removeFromCircle(groupId, userId, Instant.now())) {
            takeOut(call, userId);
        }
    }

    public void circleDeleted(UUID groupId) {
        store.deleteCircle(groupId, Instant.now()).forEach(this::announceEnd);
    }

    /** Asks LiveKit who is in the call's room, and updates the call to match. */
    public void checkRoom(CallRecord call) {
        Set<String> people;
        try {
            people = liveKitRooms.peopleIn(call.getRoomName());
        } catch (RuntimeException e) {
            log.warn("Could not ask LiveKit about call {}: {}", call.getCallId(), e.getMessage());
            return; // CallMonitor looks again soon
        }
        CallStore.Checked checked = store.checkPresence(call.getCallId(), people, Instant.now());
        checked.notAllowedInRoom().forEach(userId -> takeOut(call, userId));
        checked.ended().ifPresent(this::announceEnd);
    }

    private void takeOut(CallRecord call, UUID userId) {
        try {
            liveKitRooms.remove(call.getRoomName(), userId);
        } catch (RuntimeException e) {
            log.warn("Could not take {} out of call {}, trying again soon: {}", userId, call.getCallId(), e.getMessage());
        }
    }

    private void announceEnd(CallStore.Ended ended) {
        CallRecord call = ended.call();
        try {
            // Also disconnects anyone who is still in it
            liveKitRooms.close(call.getRoomName());
        } catch (RuntimeException e) {
            log.warn("Could not close the room of call {}, trying again soon: {}", call.getCallId(), e.getMessage());
        }
        Map<String, String> payload = payload(call);
        payload.put("endedReason", call.getEndedReason());
        events.toGroupRealtime(call.getGroupId(), "CALL_ENDED", payload);
        events.callEnded(call);
        ended.invited().forEach(userId -> events.toUser(userId, "CALL_ENDED", payload));
    }

    // ---------- lists ----------

    /**
     * The active calls this user may join, in one circle or in all of theirs. Survives refreshes and later logins.
     */
    public List<ActiveCallResponse> getActiveCalls(UUID userId, UUID groupIdFilter, String bearerToken) {
        List<CallRecord> active = groupIdFilter != null
                ? callRepository.findByStatusAndGroupId(CallRecord.STATUS_ACTIVE, groupIdFilter)
                : callRepository.findActiveInCirclesOf(userId);
        if (active.isEmpty() || (groupIdFilter != null && !groups.isMember(groupIdFilter, userId, bearerToken))) {
            return List.of();
        }
        List<CallRecord> allowed = active.stream().filter(call -> mayJoin(call, userId, bearerToken)).toList();
        Map<UUID, List<CallParticipant>> participants = participantsOf(allowed);
        return allowed.stream().map(call -> {
            List<CallParticipant> people = participants.getOrDefault(call.getCallId(), List.of());
            return new ActiveCallResponse(
                    call.getCallId(),
                    call.getEventId(),
                    call.getGroupId(),
                    call.getEventTitle(),
                    call.getHostUserId(),
                    call.getHostName(),
                    call.getStatus(),
                    call.getStartedAt(),
                    (int) people.stream().filter(CallParticipant::isJoined).count(),
                    call.getHostUserId().equals(userId),
                    people.stream().anyMatch(p -> p.getUserId().equals(userId) && p.isJoined()));
        }).toList();
    }

    private boolean mayJoin(CallRecord call, UUID userId, String bearerToken) {
        if (call.getEventId() == null) {
            return true; // Everyone in the circle, which the caller has checked
        }
        try {
            return saidYes(eventAccess.getCallContext(call.getEventId(), bearerToken), userId);
        } catch (ResponseStatusException e) {
            // One event that can't be checked must not hide the other calls
            if (e.getStatusCode().is5xxServerError()) {
                log.warn("Left call {} out of the list: {}", call.getCallId(), e.getReason());
            }
            return false;
        }
    }

    /**
     * Returns paginated call history for the authenticated user, newest first.
     * Direction is computed per-user: OUTGOING (host), MISSED (never joined ended call or marked missed), or INCOMING.
     */
    public CallHistoryPageResponse getCallHistory(UUID userId, int page, int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(50, Math.max(1, size));

        Page<CallRecord> result = callRepository.findHistoryOf(userId, PageRequest.of(safePage, safeSize));
        Map<UUID, List<CallParticipant>> participants = participantsOf(result.getContent());
        List<CallHistoryItemResponse> items = result.getContent().stream()
                .map(call -> toHistoryItem(call, participants.getOrDefault(call.getCallId(), List.of()), userId))
                .toList();
        return new CallHistoryPageResponse(items, safePage, safeSize,
                result.getTotalElements(), result.getTotalPages(), result.hasNext());
    }

    private static CallHistoryItemResponse toHistoryItem(CallRecord call, List<CallParticipant> participants, UUID userId) {
        CallParticipant mine = participants.stream().filter(p -> p.getUserId().equals(userId)).findFirst().orElse(null);
        Long durationSeconds = call.getEndedAt() != null
                ? Math.max(0L, Duration.between(call.getStartedAt(), call.getEndedAt()).getSeconds())
                : null;
        return new CallHistoryItemResponse(
                call.getCallId(),
                call.getEventId(),
                call.getGroupId(),
                call.getEventTitle(),
                call.getHostUserId(),
                call.getHostName(),
                call.getStatus(),
                resolveDirection(call, mine, userId),
                mine != null ? mine.getStatus() : null,
                call.getEndedReason(),
                call.getStartedAt(),
                call.getEndedAt(),
                durationSeconds,
                (int) participants.stream().filter(p -> p.getJoinedAt() != null).count(),
                (int) participants.stream().filter(CallParticipant::isInvited).count(),
                call.isActive() && (mine == null || !mine.isRemoved()),
                participants.stream().map(ParticipantSummary::from).toList());
    }

    private static String resolveDirection(CallRecord call, CallParticipant mine, UUID userId) {
        if (call.getHostUserId().equals(userId)) {
            return "OUTGOING";
        }
        if (mine != null && (CallParticipant.STATUS_MISSED.equals(mine.getStatus())
                || (!call.isActive() && mine.getJoinedAt() == null))) {
            return "MISSED";
        }
        return "INCOMING";
    }

    private Map<UUID, List<CallParticipant>> participantsOf(List<CallRecord> calls) {
        if (calls.isEmpty()) {
            return Map.of();
        }
        return participantRepository.findByCallIdIn(calls.stream().map(CallRecord::getCallId).toList()).stream()
                .collect(Collectors.groupingBy(CallParticipant::getCallId));
    }

    // ---------- helpers ----------

    private void requireMember(UUID groupId, UUID userId, String bearerToken) {
        if (!groups.isMember(groupId, userId, bearerToken)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only members of this circle can join its call");
        }
    }

    private static void requireYes(EventAccessClient.EventCallContext ctx, UUID userId) {
        if (!saidYes(ctx, userId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Only members who RSVP'd YES can join this event call");
        }
    }

    private static boolean saidYes(EventAccessClient.EventCallContext ctx, UUID userId) {
        return ctx.createdByUserId().equals(userId) || ctx.yesUserIds().contains(userId);
    }

    /** To anyone who has nothing to do with the call, it does not exist. */
    private CallRecord requireParticipant(UUID callId, UUID userId) {
        CallRecord call = callRepository.findById(callId).orElseThrow(CallService::notFound);
        if (!participantRepository.existsById(new CallParticipantId(callId, userId))) {
            throw notFound();
        }
        return call;
    }

    /** The call can go on without ringing, so a group-service that does not answer doesn't stop it. */
    private List<UUID> membersOrNobody(UUID groupId, String bearerToken) {
        try {
            return groups.members(groupId, bearerToken);
        } catch (RuntimeException e) {
            log.warn("Could not get the members of circle {} for its call", groupId, e);
            return List.of();
        }
    }

    private String tokenFor(CallRecord call, UUID userId, String userName) {
        return liveKitTokens.createForRoom(call.getRoomName(), userId, userName);
    }

    private static Map<String, String> payload(CallRecord call) {
        Map<String, String> payload = new HashMap<>();
        payload.put("callId", call.getCallId().toString());
        payload.put("groupId", call.getGroupId().toString());
        if (call.getEventId() != null) {
            payload.put("eventId", call.getEventId().toString());
        }
        return payload;
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Call not found");
    }

    private static ResponseStatusException alreadyEnded() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "This call has already ended");
    }

    private CallSessionResponse toResponse(CallRecord call, String token, boolean created) {
        List<ParticipantSummary> participants = participantRepository.findByCallId(call.getCallId())
                .stream().map(ParticipantSummary::from).toList();
        return new CallSessionResponse(
                call.getCallId(),
                call.getEventId(),
                call.getGroupId(),
                call.getEventTitle(),
                call.getHostUserId(),
                call.getHostName(),
                call.getStatus(),
                call.getEndedReason(),
                call.getRoomName(),
                token != null ? liveKitTokens.url() : null,
                token,
                call.getStartedAt(),
                call.getEndedAt(),
                created,
                participants);
    }
}
