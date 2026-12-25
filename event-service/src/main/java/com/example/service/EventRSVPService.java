package com.example.service;

import com.example.cache.EventCache;
import com.example.dto.RSVPListResponse;
import com.example.dto.RSVPResponse;
import com.example.dto.RSVPSummaryResponse;
import com.example.entity.Event;
import com.example.entity.EventStatus;
import com.example.entity.EventRsvp;
import com.example.entity.RsvpStatus;
import com.example.exception.EventAlreadyCancelledException;
import com.example.exception.RSVPNotFoundException;
import com.example.exception.UnauthorizedEventOperationException;
import com.example.repository.EventRSVPRepository;
import com.example.security.CurrentUserProvider;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class EventRSVPService {
    private final EventService eventService;
    private final EventRSVPRepository rsvpRepository;
    private final GroupMembershipVerifier membershipVerifier;
    private final CurrentUserProvider currentUserProvider;
    private final EventCache eventCache;

    @Transactional
    public RSVPResponse submit(UUID eventId, RsvpStatus status) {
        // Preserve membership and cancellation checks, then invalidate counts after the RSVP write commits.
        Event event = eventService.requireEvent(eventId);
        if (event.getStatus() == EventStatus.CANCELLED) throw new EventAlreadyCancelledException();
        UUID userId = currentUserProvider.currentUserId();
        if (!membershipVerifier.isMember(event.getGroupId(), userId)) {
            throw new UnauthorizedEventOperationException("User is not a member of the event group");
        }
        EventRsvp rsvp = rsvpRepository.findByEvent_EventIdAndUserId(eventId, userId)
                .map(existing -> {
                    existing.changeStatus(status);
                    return existing;
                })
                .orElseGet(() -> EventRsvp.create(event, userId, status));
        RSVPResponse response = toResponse(rsvpRepository.save(rsvp));
        eventCache.invalidateRsvpCountsAfterCommit(eventId);
        return response;
    }

    @Transactional(readOnly = true)
    public RSVPListResponse getPoll(UUID eventId) {
        // Only members of the event's group may see who is coming.
        eventService.requireMember(eventService.requireEvent(eventId).getGroupId());
        // Load poll members from PostgreSQL and use cached aggregate counts when available.
        List<RSVPResponse> responses = rsvpRepository.findAllByEvent_EventIdOrderByCreatedAtAsc(eventId)
                .stream().map(this::toResponse).toList();
        List<RSVPResponse> yes = byStatus(responses, RsvpStatus.YES);
        List<RSVPResponse> no = byStatus(responses, RsvpStatus.NO);
        List<RSVPResponse> maybe = byStatus(responses, RsvpStatus.MAYBE);
        RSVPSummaryResponse counts = eventCache.getRsvpCounts(eventId).orElseGet(() -> {
            RSVPSummaryResponse loadedCounts = new RSVPSummaryResponse(
                    yes.size(), no.size(), maybe.size(), responses.size());
            eventCache.cacheRsvpCounts(eventId, loadedCounts);
            return loadedCounts;
        });
        return new RSVPListResponse(eventId, yes, no, maybe, counts);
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

    private List<RSVPResponse> byStatus(List<RSVPResponse> responses, RsvpStatus status) {
        return responses.stream().filter(response -> response.status() == status).toList();
    }

    private RSVPResponse toResponse(EventRsvp rsvp) {
        return new RSVPResponse(rsvp.getUserId(), rsvp.getStatus());
    }
}
