package com.example.chat.poll;

import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.example.chat.cache.ChatCacheService;
import com.example.chat.exception.ChatException;
import com.example.chat.membership.GroupAccessService;
import com.example.chat.message.ChatMessage;
import com.example.chat.message.ChatMessageRepository;
import com.example.chat.message.MessageResponse;
import com.example.chat.message.MessageType;
import com.example.chat.message.PollCountsResponse;
import com.example.chat.message.PollDetailsResponse;
import com.example.chat.security.AuthenticatedUser;

@Service
public class EventPollService {
    private static final Logger log = LoggerFactory.getLogger(EventPollService.class);
    private static final Set<String> ALLOWED_VOTES = Set.of("YES", "NO", "MAYBE");

    private final EventPollRepository pollRepository;
    private final ChatMessageRepository messageRepository;
    private final EventPollClient eventPollClient;
    private final GroupAccessService groupAccessService;
    private final ChatCacheService cache;
    private final SimpMessagingTemplate messagingTemplate;
    private final Clock clock;

    @Autowired
    public EventPollService(EventPollRepository pollRepository,
                            ChatMessageRepository messageRepository,
                            EventPollClient eventPollClient,
                            GroupAccessService groupAccessService,
                            @Autowired(required = false) ChatCacheService cache,
                            @Autowired(required = false) SimpMessagingTemplate messagingTemplate,
                            Clock clock) {
        this.pollRepository = pollRepository;
        this.messageRepository = messageRepository;
        this.eventPollClient = eventPollClient;
        this.groupAccessService = groupAccessService;
        this.cache = cache;
        this.messagingTemplate = messagingTemplate;
        this.clock = clock;
    }

    public record CreatePollCommand(
            UUID eventId,
            UUID groupId,
            UUID creatorId,
            String creatorName,
            String title,
            String description,
            String location,
            String startDateTime,
            String endDateTime,
            String eventStatus,
            PollCountsResponse initialCounts) {
    }

    public record CreatePollResult(Long messageId, boolean alreadyExisted) {
    }

    public record NotifyPollUpdatedCommand(
            UUID eventId,
            UUID groupId,
            String eventStatus,
            PollCountsResponse counts,
            String title,
            String location,
            String startDateTime,
            String endDateTime) {
    }

    /**
     * Posts a single YES / NO / MAYBE poll message for an event into its group chat.
     * Idempotent: retrying with the same eventId returns the existing messageId.
     */
    @Transactional
    public CreatePollResult createEventPoll(CreatePollCommand command) {
        Optional<EventPoll> existing = pollRepository.findById(command.eventId());
        if (existing.isPresent()) {
            return new CreatePollResult(existing.get().getMessageId(), true);
        }

        String displayName = (command.creatorName() != null && !command.creatorName().isBlank())
                ? command.creatorName().trim()
                : resolveCachedOrShortName(command.creatorId());
        PollCountsResponse counts = command.initialCounts() != null
                ? command.initialCounts()
                : PollCountsResponse.empty();
        Instant now = clock.instant();

        ChatMessage savedMessage;
        EventPoll savedPoll;
        try {
            savedMessage = messageRepository.saveAndFlush(new ChatMessage(
                    command.groupId(),
                    command.creatorId(),
                    displayName,
                    MessageType.EVENT_POLL,
                    command.title(),
                    command.eventId(),
                    now));
            savedPoll = pollRepository.saveAndFlush(new EventPoll(
                    command.eventId(),
                    command.groupId(),
                    savedMessage.getId(),
                    command.title(),
                    command.description(),
                    command.location(),
                    command.startDateTime(),
                    command.endDateTime(),
                    command.eventStatus(),
                    now));
        } catch (DataIntegrityViolationException duplicate) {
            // Another concurrent retry already inserted the poll for this eventId.
            EventPoll concurrent = pollRepository.findById(command.eventId()).orElseThrow(() -> duplicate);
            return new CreatePollResult(concurrent.getMessageId(), true);
        }

        PollDetailsResponse pollResponse = toPollResponse(savedPoll, counts, null);
        MessageResponse messageResponse = MessageResponse.from(savedMessage, pollResponse);

        afterCommit(() -> {
            if (cache != null) {
                cache.putPollDetails(savedPoll.getEventId(), toCachedDetails(savedPoll));
                cache.putPollCounts(savedPoll.getEventId(), counts);
                cache.appendRecentMessage(savedPoll.getGroupId(), messageResponse);
            }
            if (messagingTemplate != null) {
                messagingTemplate.convertAndSend("/topic/groups/" + savedPoll.getGroupId(), messageResponse);
            }
        });

        return new CreatePollResult(savedMessage.getId(), false);
    }

    /**
     * Casts or changes the authenticated user's vote by calling event-service over gRPC.
     * event-service remains the single source of truth for EventRsvp rows.
     */
    public PollDetailsResponse vote(UUID groupId, UUID eventId, String rawVote, AuthenticatedUser user) {
        String normalizedVote = normalizeVote(rawVote);
        groupAccessService.requireMember(groupId, user);

        EventPoll poll = pollRepository.findById(eventId)
                .filter(found -> found.getGroupId().equals(groupId))
                .orElseThrow(() -> new ChatException(HttpStatus.NOT_FOUND, "POLL_NOT_FOUND",
                        "Event poll not found in this group"));

        PollSummaryData updated = eventPollClient.submitVote(eventId, normalizedVote, user.accessToken());
        PollCountsResponse counts = updated.counts() != null ? updated.counts() : PollCountsResponse.empty();
        String status = (updated.eventStatus() != null && !updated.eventStatus().isBlank())
                ? updated.eventStatus()
                : poll.getEventStatus();

        if (!status.equals(poll.getEventStatus())) {
            poll.updateMetadata(null, null, null, null, status);
            pollRepository.save(poll);
        }

        if (cache != null) {
            cache.putPollCounts(eventId, counts);
            cache.putPollDetails(eventId, toCachedDetails(poll));
        }
        if (messagingTemplate != null) {
            messagingTemplate.convertAndSend("/topic/groups/" + groupId,
                    PollBroadcastEvent.updated(poll, counts, clock.instant()));
        }

        String myVote = updated.myVote() != null ? updated.myVote() : normalizedVote;
        return toPollResponse(poll, counts, myVote);
    }

    /**
     * Handles notifications from event-service when a vote or event update happens outside chat.
     */
    @Transactional
    public boolean notifyPollUpdated(NotifyPollUpdatedCommand command) {
        Optional<EventPoll> existingOpt = pollRepository.findById(command.eventId());
        if (existingOpt.isEmpty()) {
            // Also support fallback EVENT_ACTIVITY messages stored in chat_messages with eventId.
            Optional<ChatMessage> fallbackMessage = messageRepository.findByEventId(command.eventId());
            if (fallbackMessage.isPresent()
                    && (command.groupId() == null || fallbackMessage.get().getGroupId().equals(command.groupId()))) {
                ChatMessage msg = fallbackMessage.get();
                PollCountsResponse counts = command.counts() != null ? command.counts() : PollCountsResponse.empty();
                PollBroadcastEvent broadcast = new PollBroadcastEvent(
                        "POLL_UPDATED",
                        command.eventId(),
                        msg.getGroupId(),
                        msg.getId(),
                        prefer(command.title(), msg.getContent()),
                        command.location(),
                        command.startDateTime(),
                        command.endDateTime(),
                        command.eventStatus(),
                        counts,
                        clock.instant());
                afterCommit(() -> {
                    if (cache != null) {
                        cache.putPollCounts(command.eventId(), counts);
                        cache.evictRecentMessages(msg.getGroupId());
                    }
                    if (messagingTemplate != null) {
                        messagingTemplate.convertAndSend("/topic/groups/" + msg.getGroupId(), broadcast);
                    }
                });
                return true;
            }
            log.info("Ignoring poll update for unknown eventId {} (poll not created yet)", command.eventId());
            return false;
        }
        EventPoll poll = existingOpt.get();
        if (command.groupId() != null && !poll.getGroupId().equals(command.groupId())) {
            log.warn("Poll update group mismatch for event {}: expected {}, got {}",
                    command.eventId(), poll.getGroupId(), command.groupId());
            return false;
        }

        poll.updateMetadata(command.title(), command.location(),
                command.startDateTime(), command.endDateTime(), command.eventStatus());
        pollRepository.save(poll);

        PollCountsResponse counts = command.counts() != null ? command.counts() : PollCountsResponse.empty();

        afterCommit(() -> {
            if (cache != null) {
                cache.putPollCounts(poll.getEventId(), counts);
                cache.putPollDetails(poll.getEventId(), toCachedDetails(poll));
                // Force next latest-page read to pick up updated event metadata cleanly.
                cache.evictRecentMessages(poll.getGroupId());
            }
            if (messagingTemplate != null) {
                messagingTemplate.convertAndSend("/topic/groups/" + poll.getGroupId(),
                        PollBroadcastEvent.updated(poll, counts, clock.instant()));
            }
        });

        return true;
    }

    /**
     * Hydrates poll metadata, live counts, and the calling user's own vote for history responses.
     */
    public Map<UUID, PollDetailsResponse> hydratePolls(Collection<UUID> eventIds, AuthenticatedUser user) {
        if (eventIds == null || eventIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, EventPoll> pollsById = new LinkedHashMap<>();
        for (EventPoll poll : pollRepository.findByEventIdIn(eventIds)) {
            pollsById.put(poll.getEventId(), poll);
        }

        // Always request per-user summaries from event-service so myVote is accurate and never leaked.
        Map<UUID, PollSummaryData> liveSummaries = eventPollClient.getPollSummaries(eventIds, user.accessToken());

        Map<UUID, PollDetailsResponse> hydrated = new LinkedHashMap<>();
        for (UUID eventId : eventIds) {
            EventPoll poll = pollsById.get(eventId);
            PollSummaryData summary = liveSummaries.get(eventId);

            if (summary != null) {
                PollCountsResponse counts = summary.counts() != null ? summary.counts() : PollCountsResponse.empty();
                if (cache != null) {
                    cache.putPollCounts(eventId, counts);
                }
                if (poll != null) {
                    hydrated.put(eventId, new PollDetailsResponse(
                            eventId,
                            prefer(summary.title(), poll.getTitle()),
                            poll.getDescription(),
                            prefer(summary.location(), poll.getLocation()),
                            prefer(summary.startDateTime(), poll.getStartDateTime()),
                            prefer(summary.endDateTime(), poll.getEndDateTime()),
                            prefer(summary.eventStatus(), poll.getEventStatus()),
                            counts,
                            summary.myVote()));
                } else {
                    hydrated.put(eventId, new PollDetailsResponse(
                            eventId, summary.title(), null, summary.location(),
                            summary.startDateTime(), summary.endDateTime(),
                            summary.eventStatus(), counts, summary.myVote()));
                }
            } else if (poll != null) {
                // event-service temporarily unreachable: fall back to cached counts (myVote unknown -> null).
                PollCountsResponse counts = (cache != null ? cache.getPollCounts(eventId) : Optional.<PollCountsResponse>empty())
                        .orElseGet(PollCountsResponse::empty);
                hydrated.put(eventId, toPollResponse(poll, counts, null));
            }
        }
        return hydrated;
    }

    private String resolveCachedOrShortName(UUID userId) {
        if (cache != null) {
            Optional<String> cached = cache.getUsername(userId);
            if (cached.isPresent()) {
                return cached.get();
            }
        }
        return userId.toString().substring(0, 8);
    }

    private static String normalizeVote(String rawVote) {
        if (rawVote == null || rawVote.isBlank()) {
            throw new ChatException(HttpStatus.BAD_REQUEST, "INVALID_VOTE",
                    "Vote must be YES, NO, or MAYBE");
        }
        String normalized = rawVote.trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_VOTES.contains(normalized)) {
            throw new ChatException(HttpStatus.BAD_REQUEST, "INVALID_VOTE",
                    "Vote must be YES, NO, or MAYBE");
        }
        return normalized;
    }

    private static PollDetailsResponse toPollResponse(EventPoll poll, PollCountsResponse counts, String myVote) {
        return new PollDetailsResponse(
                poll.getEventId(),
                poll.getTitle(),
                poll.getDescription(),
                poll.getLocation(),
                poll.getStartDateTime(),
                poll.getEndDateTime(),
                poll.getEventStatus(),
                counts != null ? counts : PollCountsResponse.empty(),
                myVote);
    }

    private static ChatCacheService.CachedPollDetails toCachedDetails(EventPoll poll) {
        return new ChatCacheService.CachedPollDetails(
                poll.getEventId(),
                poll.getGroupId(),
                poll.getMessageId(),
                poll.getTitle(),
                poll.getDescription(),
                poll.getLocation(),
                poll.getStartDateTime(),
                poll.getEndDateTime(),
                poll.getEventStatus());
    }

    private static String prefer(String primary, String fallback) {
        return (primary != null && !primary.isBlank()) ? primary : fallback;
    }

    private static void afterCommit(Runnable action) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            action.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                action.run();
            }
        });
    }
}
