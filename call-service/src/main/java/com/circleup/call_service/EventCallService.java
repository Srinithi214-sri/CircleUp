package com.circleup.call_service;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Persistent event call lifecycle: start (event creator only), join (YES group members only),
 * leave, host-only end, and LiveKit dropped-connection cleanup.
 */
@Service
public class EventCallService {
    private static final Logger log = LoggerFactory.getLogger(EventCallService.class);
    static final Duration CONNECTING_LEASE = Duration.ofSeconds(20);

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

    private final CallRecordRepository callRepository;
    private final CallParticipantRepository participantRepository;
    private final GroupMembershipClient groups;
    private final EventAccessClient eventAccess;
    private final LiveKitTokens liveKitTokens;
    private final LiveKitRooms liveKitRooms;
    private final CallEvents events;
    private final Map<UUID, Map<String, Instant>> connectingByCall = new ConcurrentHashMap<>();

    @Autowired
    public EventCallService(CallRecordRepository callRepository,
                            CallParticipantRepository participantRepository,
                            GroupMembershipClient groups,
                            EventAccessClient eventAccess,
                            LiveKitTokens liveKitTokens,
                            LiveKitRooms liveKitRooms,
                            CallEvents events) {
        this.callRepository = callRepository;
        this.participantRepository = participantRepository;
        this.groups = groups;
        this.eventAccess = eventAccess;
        this.liveKitTokens = liveKitTokens;
        this.liveKitRooms = liveKitRooms;
        this.events = events;
    }

    /** Starts an event call (event creator only) or returns the already-active call for the event. */
    @Transactional
    public CallSessionResponse startEventCall(UUID eventId, UUID userId, String userName, String bearerToken) {
        EventAccessClient.EventCallContext ctx = eventAccess.getCallContext(eventId, bearerToken);
        if (!"SCHEDULED".equals(ctx.eventStatus())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Cannot start a call for a " + ctx.eventStatus() + " event");
        }
        if (!groups.isMember(ctx.groupId(), userId, bearerToken)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only group members can access this event call");
        }

        Optional<CallRecord> existing = callRepository.findByEventIdAndStatus(eventId, CallRecord.STATUS_ACTIVE);
        if (existing.isPresent()) {
            return joinExisting(existing.get(), ctx, userId, userName);
        }

        // Policy: ONLY the event creator may start a call (not group admins).
        if (!ctx.createdByUserId().equals(userId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the event creator can start a call");
        }

        Instant now = Instant.now();
        String roomName = LiveKitTokens.eventRoom(eventId);
        CallRecord created;
        try {
            created = callRepository.saveAndFlush(CallRecord.startEventCall(
                    eventId, ctx.groupId(), ctx.title(), userId, userName, roomName, now));
        } catch (DataIntegrityViolationException race) {
            CallRecord winner = callRepository.findByEventIdAndStatus(eventId, CallRecord.STATUS_ACTIVE)
                    .orElseThrow(() -> race);
            return joinExisting(winner, ctx, userId, userName);
        }

        participantRepository.save(CallParticipant.hostJoined(created.getCallId(), userId, now));
        for (UUID yesUserId : ctx.yesUserIds()) {
            if (!yesUserId.equals(userId)) {
                participantRepository.save(CallParticipant.invited(created.getCallId(), yesUserId, now));
            }
        }
        recordConnecting(created.getCallId(), userId, now);

        String lkToken = liveKitTokens.createForRoom(roomName, userId, resolveName(userName));
        Map<String, String> payload = new HashMap<>();
        payload.put("callId", created.getCallId().toString());
        payload.put("eventId", eventId.toString());
        payload.put("groupId", ctx.groupId().toString());
        payload.put("eventTitle", ctx.title());
        payload.put("callerName", created.getHostName());
        payload.put("hostUserId", userId.toString());
        payload.put("startedAt", created.getStartedAt().toString());

        events.toGroupRealtime(ctx.groupId(), "CALL_STARTED", payload);
        events.toCircle(ctx.groupId(), "CALL_STARTED", userId, created.getHostName());
        for (UUID yesUserId : ctx.yesUserIds()) {
            if (!yesUserId.equals(userId)) {
                events.toUser(yesUserId, "CALL_STARTED", payload);
            }
        }
        return toResponse(created, lkToken, true);
    }

    /**
     * Lists currently active event calls that the authenticated user is allowed to join
     * (group member with YES RSVP or event creator). Survives refreshes and later logins.
     */
    @Transactional(readOnly = true)
    public List<ActiveCallResponse> getActiveCalls(UUID userId, UUID groupIdFilter, String bearerToken) {
        List<CallRecord> active = groupIdFilter != null
                ? callRepository.findByStatusAndGroupId(CallRecord.STATUS_ACTIVE, groupIdFilter)
                : callRepository.findByStatus(CallRecord.STATUS_ACTIVE);
        if (active.isEmpty()) {
            return List.of();
        }
        List<ActiveCallResponse> result = new java.util.ArrayList<>();
        for (CallRecord call : active) {
            if (call.getEventId() == null) {
                continue;
            }
            EventAccessClient.EventCallContext ctx;
            try {
                ctx = eventAccess.getCallContext(call.getEventId(), bearerToken);
            } catch (ResponseStatusException e) {
                if (e.getStatusCode().value() == HttpStatus.FORBIDDEN.value()
                        || e.getStatusCode().value() == HttpStatus.NOT_FOUND.value()) {
                    continue;
                }
                throw e;
            }
            boolean isCreator = ctx.createdByUserId().equals(userId);
            boolean isYesMember = ctx.yesUserIds().contains(userId);
            if (!isCreator && !isYesMember) {
                continue;
            }
            List<CallParticipant> participants = participantRepository.findByCallId(call.getCallId());
            int joinedCount = (int) participants.stream().filter(CallParticipant::isJoined).count();
            boolean alreadyJoined = participants.stream()
                    .anyMatch(p -> p.getUserId().equals(userId) && p.isJoined());
            result.add(new ActiveCallResponse(
                    call.getCallId(),
                    call.getEventId(),
                    call.getGroupId(),
                    call.getEventTitle(),
                    call.getHostUserId(),
                    call.getHostName(),
                    call.getStatus(),
                    call.getStartedAt(),
                    joinedCount,
                    call.getHostUserId().equals(userId),
                    alreadyJoined));
        }
        return result;
    }

    /**
     * Returns paginated call history for the authenticated user, newest first.
     * Direction is computed per-user: OUTGOING (host), MISSED (never joined ended call or marked missed), or INCOMING.
     */
    @Transactional(readOnly = true)
    public CallHistoryPageResponse getCallHistory(UUID userId, int page, int size) {
        int safePage = Math.max(0, page);
        int safeSize = Math.min(50, Math.max(1, size));

        List<CallParticipant> myRows = participantRepository.findByUserIdOrderByUpdatedAtDesc(userId);
        if (myRows.isEmpty()) {
            return new CallHistoryPageResponse(List.of(), safePage, safeSize, 0L, 0, false);
        }
        Map<UUID, CallParticipant> myByCall = new HashMap<>();
        for (CallParticipant row : myRows) {
            myByCall.put(row.getCallId(), row);
        }
        List<UUID> callIds = List.copyOf(myByCall.keySet());
        Pageable pageable = PageRequest.of(safePage, safeSize);
        Page<CallRecord> result = callRepository.findByCallIdInOrderByStartedAtDesc(callIds, pageable);

        List<CallHistoryItemResponse> items = new java.util.ArrayList<>();
        for (CallRecord call : result.getContent()) {
            CallParticipant mine = myByCall.get(call.getCallId());
            List<CallParticipant> allParticipants = participantRepository.findByCallId(call.getCallId());
            int joinedCount = (int) allParticipants.stream()
                    .filter(p -> p.getJoinedAt() != null || p.isJoined())
                    .count();
            int invitedCount = (int) allParticipants.stream()
                    .filter(CallParticipant::isInvited)
                    .count();
            String direction = resolveDirection(call, mine, userId);
            Long durationSeconds = call.getEndedAt() != null
                    ? Math.max(0L, Duration.between(call.getStartedAt(), call.getEndedAt()).getSeconds())
                    : null;
            items.add(new CallHistoryItemResponse(
                    call.getCallId(),
                    call.getEventId(),
                    call.getGroupId(),
                    call.getEventTitle(),
                    call.getHostUserId(),
                    call.getHostName(),
                    call.getStatus(),
                    direction,
                    mine != null ? mine.getStatus() : null,
                    call.getEndedReason(),
                    call.getStartedAt(),
                    call.getEndedAt(),
                    durationSeconds,
                    joinedCount,
                    invitedCount,
                    call.isActive(),
                    allParticipants.stream().map(ParticipantSummary::from).toList()));
        }
        return new CallHistoryPageResponse(
                items,
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                result.getTotalPages(),
                result.hasNext());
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

    /** Joins an active event call. Only group members with YES RSVP (or the event creator) may join. */
    @Transactional
    public CallSessionResponse joinCall(UUID callId, UUID userId, String userName, String bearerToken) {
        CallRecord call = callRepository.findById(callId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Call not found"));
        if (!call.isActive()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This call has already ended");
        }
        EventAccessClient.EventCallContext ctx = eventAccess.getCallContext(call.getEventId(), bearerToken);
        if (!groups.isMember(call.getGroupId(), userId, bearerToken)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only members of this circle can join this call");
        }
        return joinExisting(call, ctx, userId, userName);
    }

    /** Marks caller as LEFT and ends the call automatically if nobody remains. */
    @Transactional
    public CallSessionResponse leaveCall(UUID callId, UUID userId) {
        CallRecord call = callRepository.findById(callId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Call not found"));
        if (!call.isActive()) {
            return toResponse(call, null, false);
        }
        Instant now = Instant.now();
        participantRepository.findById(new CallParticipantId(callId, userId)).ifPresent(p -> {
            p.markLeft(now);
            participantRepository.save(p);
        });
        Map<String, Instant> leases = connectingByCall.get(callId);
        if (leases != null) {
            leases.remove(userId.toString());
        }
        boolean anyoneLeft = participantRepository.findByCallId(callId).stream().anyMatch(CallParticipant::isJoined)
                || (leases != null && leases.values().stream().anyMatch(t -> t.plus(CONNECTING_LEASE).isAfter(now)));
        if (!anyoneLeft) {
            finishCall(call, CallRecord.REASON_ALL_LEFT, now);
        }
        return toResponse(call, null, false);
    }

    /** Ends an active call immediately. Host only. */
    @Transactional
    public CallSessionResponse endCall(UUID callId, UUID userId) {
        CallRecord call = callRepository.findById(callId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Call not found"));
        if (!call.getHostUserId().equals(userId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the call host can end this call");
        }
        if (call.isActive()) {
            finishCall(call, CallRecord.REASON_HOST_ENDED, Instant.now());
        }
        return toResponse(call, null, false);
    }

    /** Polls LiveKit every 3s for active event calls to clean up dropped connections & empty rooms. */
    @Scheduled(fixedDelay = 3000)
    public void endEmptyActiveCalls() {
        for (CallRecord call : callRepository.findByStatus(CallRecord.STATUS_ACTIVE)) {
            Set<String> people;
            try {
                people = liveKitRooms.peopleInRoom(call.getRoomName());
            } catch (RuntimeException e) {
                log.warn("Could not ask LiveKit about call {}: {}", call.getCallId(), e.getMessage());
                continue;
            }
            reconcileRoomPresence(call.getCallId(), people, Instant.now());
        }
    }

    @Transactional
    void reconcileRoomPresence(UUID callId, Set<String> peopleInRoom, Instant now) {
        Optional<CallRecord> opt = callRepository.findById(callId);
        if (opt.isEmpty() || !opt.get().isActive()) {
            connectingByCall.remove(callId);
            return;
        }
        CallRecord call = opt.get();
        Map<String, Instant> leases = connectingByCall.computeIfAbsent(callId, ignored -> new ConcurrentHashMap<>());
        leases.entrySet().removeIf(e -> peopleInRoom.contains(e.getKey())
                || e.getValue().plus(CONNECTING_LEASE).isBefore(now));

        for (CallParticipant p : participantRepository.findByCallId(callId)) {
            String uid = p.getUserId().toString();
            if (p.isJoined() && !peopleInRoom.contains(uid) && !leases.containsKey(uid)) {
                p.markLeft(now);
                participantRepository.save(p);
            }
        }
        if (peopleInRoom.isEmpty() && leases.isEmpty()) {
            finishCall(call, CallRecord.REASON_ALL_LEFT, now);
        }
    }

    private CallSessionResponse joinExisting(CallRecord call, EventAccessClient.EventCallContext ctx,
                                             UUID userId, String userName) {
        boolean isCreator = ctx.createdByUserId().equals(userId);
        boolean isYesMember = ctx.yesUserIds().contains(userId);
        if (!isCreator && !isYesMember) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "Only members who RSVP'd YES can join this event call");
        }
        Instant now = Instant.now();
        CallParticipant participant = participantRepository
                .findById(new CallParticipantId(call.getCallId(), userId))
                .orElseGet(() -> CallParticipant.invited(call.getCallId(), userId, now));
        participant.markJoined(now);
        participantRepository.save(participant);
        recordConnecting(call.getCallId(), userId, now);

        events.toUser(userId, "CALL_JOINED", Map.of(
                "callId", call.getCallId().toString(),
                "eventId", call.getEventId().toString(),
                "groupId", call.getGroupId().toString()));
        String lkToken = liveKitTokens.createForRoom(call.getRoomName(), userId, resolveName(userName));
        return toResponse(call, lkToken, false);
    }

    private void finishCall(CallRecord call, String reason, Instant now) {
        call.end(reason, now);
        callRepository.save(call);
        connectingByCall.remove(call.getCallId());

        List<CallParticipant> participants = participantRepository.findByCallId(call.getCallId());
        for (CallParticipant p : participants) {
            p.markMissedIfNeverJoined(now);
            participantRepository.save(p);
        }

        Map<String, String> payload = new HashMap<>();
        payload.put("callId", call.getCallId().toString());
        if (call.getEventId() != null) {
            payload.put("eventId", call.getEventId().toString());
        }
        payload.put("groupId", call.getGroupId().toString());
        payload.put("endedReason", reason);

        events.toGroupRealtime(call.getGroupId(), "CALL_ENDED", payload);
        events.toCircle(call.getGroupId(), "CALL_ENDED", call.getHostUserId(), call.getHostName());
        for (CallParticipant p : participants) {
            if (p.isInvited()) {
                events.toUser(p.getUserId(), "CALL_ENDED", payload);
            }
        }
    }

    private void recordConnecting(UUID callId, UUID userId, Instant now) {
        connectingByCall.computeIfAbsent(callId, ignored -> new ConcurrentHashMap<>())
                .put(userId.toString(), now);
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

    private static String resolveName(String name) {
        return name == null || name.isBlank() ? "Member" : name.trim();
    }
}
