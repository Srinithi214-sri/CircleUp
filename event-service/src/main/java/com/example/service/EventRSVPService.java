package com.example.service;

import com.example.cache.EventCache;
import com.example.dto.RSVPListResponse;
import com.example.dto.RSVPResponse;
import com.example.dto.RSVPSummaryResponse;
import com.example.entity.Event;
import com.example.entity.EventRsvp;
import com.example.entity.EventStatus;
import com.example.entity.RsvpStatus;
import com.example.exception.EventAlreadyCancelledException;
import com.example.exception.InvalidEventStateException;
import com.example.exception.RSVPNotFoundException;
import com.example.exception.RsvpDeadlinePassedException;
import com.example.exception.UnauthorizedEventOperationException;
import com.example.exception.UserNotGroupMemberException;
import com.example.repository.EventRSVPRepository;
import com.example.security.CurrentUserProvider;
import com.example.service.ChatPollClient.EventPollUpdatePayload;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class EventRSVPService {
    private final EventService eventService;
    private final EventRSVPRepository rsvpRepository;
    private final GroupMembershipVerifier membershipVerifier;
    private final CurrentUserProvider currentUserProvider;
    private final EventCache eventCache;
    private final EventPollPublisher pollPublisher;

    @Autowired
    public EventRSVPService(EventService eventService,
                            EventRSVPRepository rsvpRepository,
                            GroupMembershipVerifier membershipVerifier,
                            CurrentUserProvider currentUserProvider,
                            EventCache eventCache,
                            @Autowired(required = false) EventPollPublisher pollPublisher) {
        this.eventService = eventService;
        this.rsvpRepository = rsvpRepository;
        this.membershipVerifier = membershipVerifier;
        this.currentUserProvider = currentUserProvider;
        this.eventCache = eventCache;
        this.pollPublisher = pollPublisher;
    }

    public EventRSVPService(EventService eventService,
                            EventRSVPRepository rsvpRepository,
                            GroupMembershipVerifier membershipVerifier,
                            CurrentUserProvider currentUserProvider,
                            EventCache eventCache) {
        this(eventService, rsvpRepository, membershipVerifier, currentUserProvider, eventCache, null);
    }

    @Transactional
    public RSVPResponse submit(UUID eventId, RsvpStatus status) {
        // PESSIMISTIC_READ serializes RSVP writes against concurrent event cancellation/deletion.
        Event event = eventService.requireEventForReadLock(eventId);
        if (event.getStatus() == EventStatus.CANCELLED) {
            throw new EventAlreadyCancelledException();
        }
        if (event.getStatus() == EventStatus.COMPLETED) {
            throw new InvalidEventStateException("Cannot RSVP to a completed event");
        }
        if (event.isRsvpDeadlinePassed(Instant.now())) {
            throw new RsvpDeadlinePassedException();
        }
        UUID userId = currentUserProvider.currentUserId();
        if (!membershipVerifier.isMember(event.getGroupId(), userId)) {
            throw new UnauthorizedEventOperationException("User is not a member of the event group");
        }

        // EV-008: Atomic PostgreSQL upsert prevents duplicate rows under concurrent first-time RSVPs.
        rsvpRepository.upsertRsvp(UUID.randomUUID(), eventId, userId, status.name(), Instant.now());
        eventCache.invalidateRsvpCountsAfterCommit(eventId);

        if (pollPublisher != null) {
            RSVPSummaryResponse counts = computeCountsFromDb(eventId);
            pollPublisher.publishUpdatedAfterCommit(EventPollUpdatePayload.from(event, counts));
        }
        return new RSVPResponse(userId, status);
    }

    @Transactional(readOnly = true)
    public RSVPListResponse getPoll(UUID eventId) {
        Event event = eventService.requireEvent(eventId);
        // EV-002: Only group members can read event RSVP polls and participant lists.
        if (!membershipVerifier.isMember(event.getGroupId(), currentUserProvider.currentUserId())) {
            throw new UserNotGroupMemberException(event.getGroupId());
        }
        // EV-005: Always compute summary counts from the same PostgreSQL rows as the lists.
        List<RSVPResponse> responses = rsvpRepository.findAllByEvent_EventIdOrderByCreatedAtAsc(eventId)
                .stream().map(this::toResponse).toList();
        List<RSVPResponse> yes = byStatus(responses, RsvpStatus.YES);
        List<RSVPResponse> no = byStatus(responses, RsvpStatus.NO);
        List<RSVPResponse> maybe = byStatus(responses, RsvpStatus.MAYBE);
        RSVPSummaryResponse counts = new RSVPSummaryResponse(yes.size(), no.size(), maybe.size(), responses.size());
        eventCache.cacheRsvpCounts(eventId, counts);
        return new RSVPListResponse(eventId, yes, no, maybe, counts);
    }

    @Transactional(readOnly = true)
    public RSVPSummaryResponse getCounts(UUID eventId) {
        return eventCache.getRsvpCounts(eventId).orElseGet(() -> {
            RSVPSummaryResponse loaded = computeCountsFromDb(eventId);
            eventCache.cacheRsvpCounts(eventId, loaded);
            return loaded;
        });
    }

    @Transactional(readOnly = true)
    public Map<UUID, RSVPSummaryResponse> getCountsByEventIds(Collection<UUID> eventIds) {
        if (eventIds == null || eventIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, long[]> tallies = new LinkedHashMap<>();
        for (UUID id : eventIds) {
            tallies.put(id, new long[3]);
        }
        for (EventRSVPRepository.EventStatusCount row : rsvpRepository.countByEventIdsAndStatus(eventIds)) {
            long[] bucket = tallies.computeIfAbsent(row.getEventId(), ignored -> new long[3]);
            switch (row.getStatus()) {
                case YES -> bucket[0] = row.getCnt();
                case NO -> bucket[1] = row.getCnt();
                case MAYBE -> bucket[2] = row.getCnt();
            }
        }
        Map<UUID, RSVPSummaryResponse> result = new LinkedHashMap<>();
        tallies.forEach((id, bucket) ->
                result.put(id, new RSVPSummaryResponse(bucket[0], bucket[1], bucket[2],
                        bucket[0] + bucket[1] + bucket[2])));
        return result;
    }

    @Transactional(readOnly = true)
    public Map<UUID, RsvpStatus> getUserVotesByEventIds(Collection<UUID> eventIds, UUID userId) {
        if (eventIds == null || eventIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, RsvpStatus> votes = new LinkedHashMap<>();
        for (EventRsvp rsvp : rsvpRepository.findAllByEvent_EventIdInAndUserId(eventIds, userId)) {
            votes.put(rsvp.getEvent().getEventId(), rsvp.getStatus());
        }
        return votes;
    }

    @Transactional(readOnly = true)
    public RSVPResponse getMemberRsvp(UUID eventId, UUID requestedUserId) {
        Event event = eventService.requireEvent(eventId);
        UUID requesterId = currentUserProvider.currentUserId();
        if (!requesterId.equals(requestedUserId) && !requesterId.equals(event.getCreatedBy())) {
            throw new UnauthorizedEventOperationException("Only the RSVP owner or event creator can view this RSVP");
        }
        return rsvpRepository.findByEvent_EventIdAndUserId(eventId, requestedUserId)
                .map(this::toResponse).orElseThrow(() -> new RSVPNotFoundException(eventId, requestedUserId));
    }

    private RSVPSummaryResponse computeCountsFromDb(UUID eventId) {
        return getCountsByEventIds(List.of(eventId))
                .getOrDefault(eventId, new RSVPSummaryResponse(0, 0, 0, 0));
    }

    private List<RSVPResponse> byStatus(List<RSVPResponse> responses, RsvpStatus status) {
        return responses.stream().filter(response -> response.status() == status).toList();
    }

    private RSVPResponse toResponse(EventRsvp rsvp) {
        return new RSVPResponse(rsvp.getUserId(), rsvp.getStatus());
    }
}
