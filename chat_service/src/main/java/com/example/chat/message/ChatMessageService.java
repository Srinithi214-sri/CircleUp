package com.example.chat.message;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.example.chat.cache.ChatCacheService;
import com.example.chat.exception.ChatException;
import com.example.chat.membership.GroupAccessService;
import com.example.chat.poll.EventPollService;
import com.example.chat.security.AuthenticatedUser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

@Service
public class ChatMessageService {
    private final ChatMessageRepository repository;
    private final GroupAccessService groupAccessService;
    private final ChatCacheService cache;
    private final EventPollService pollService;
    private final Clock clock;
    private final int maximumMessageLength;
    private final int defaultLimit;
    private final int maximumPageSize;

    public ChatMessageService(ChatMessageRepository repository,
                              GroupAccessService groupAccessService,
                              Clock clock,
                              int maximumMessageLength,
                              int maximumPageSize) {
        this(repository, groupAccessService, null, null, clock, maximumMessageLength, 50, maximumPageSize);
    }

    @Autowired
    public ChatMessageService(ChatMessageRepository repository,
                              GroupAccessService groupAccessService,
                              @Autowired(required = false) ChatCacheService cache,
                              @Autowired(required = false) EventPollService pollService,
                              Clock clock,
                              @Value("${chat.message.max-length:2000}") int maximumMessageLength,
                              @Value("${chat.history.default-limit:50}") int defaultLimit,
                              @Value("${chat.history.max-page-size:100}") int maximumPageSize) {
        this.repository = repository;
        this.groupAccessService = groupAccessService;
        this.cache = cache;
        this.pollService = pollService;
        this.clock = clock;
        this.maximumMessageLength = maximumMessageLength;
        this.defaultLimit = defaultLimit;
        this.maximumPageSize = maximumPageSize;
    }

    private final ObjectMapper objectMapper = new ObjectMapper();

    /** Result of publishing a structured activity message (idempotent on groupId + type + referenceId). */
    public record ActivityResult(MessageResponse message, boolean created) {
    }

    /** Persists the message in PostgreSQL before returning it for broadcast. */
    public MessageResponse send(UUID groupId, String content, AuthenticatedUser sender) {
        String validContent = validateContent(content);
        groupAccessService.requireMember(groupId, sender);
        String senderUsername = groupAccessService.resolveUsername(
                groupId, sender.userId(), sender.resolvedDisplayName(), sender.accessToken());

        ChatMessage saved = repository.save(new ChatMessage(
                groupId, sender.userId(), senderUsername, validContent, clock.instant()));
        MessageResponse response = MessageResponse.from(saved);

        if (cache != null) {
            cache.appendRecentMessage(groupId, response);
        }
        return response;
    }

    /**
     * Persists a structured activity message (expense, settlement, or event) idempotently so retries
     * never create duplicate cards in the group chat. Does not trigger duplicate CHAT notifications;
     * the owning service handles business notifications.
     */
    public ActivityResult recordActivity(UUID groupId, ActivityMessageRequest request, AuthenticatedUser sender) {
        if (request == null || request.type() == null || !request.type().isActivity()) {
            throw new ChatException(HttpStatus.BAD_REQUEST, "INVALID_ACTIVITY_TYPE",
                    "Activity type must be EXPENSE_ACTIVITY, SETTLEMENT_ACTIVITY, or EVENT_ACTIVITY");
        }
        if (request.referenceId() == null) {
            throw new ChatException(HttpStatus.BAD_REQUEST, "MISSING_REFERENCE_ID",
                    "referenceId is required for activity messages");
        }
        String content = validateContent(request.content());
        groupAccessService.requireMember(groupId, sender);

        Optional<ChatMessage> existing = repository.findByGroupIdAndMessageTypeAndReferenceId(
                groupId, request.type(), request.referenceId());
        if (existing.isPresent()) {
            return new ActivityResult(MessageResponse.from(existing.get()), false);
        }
        if (request.type() == MessageType.EVENT_ACTIVITY) {
            Optional<ChatMessage> existingPoll = repository.findByEventId(request.referenceId());
            if (existingPoll.isPresent() && groupId.equals(existingPoll.get().getGroupId())) {
                return new ActivityResult(MessageResponse.from(existingPoll.get()), false);
            }
        }

        String senderUsername = groupAccessService.resolveUsername(
                groupId, sender.userId(), sender.resolvedDisplayName(), sender.accessToken());
        String metadataJson = serializeMetadata(request.metadata());
        UUID eventId = request.type() == MessageType.EVENT_ACTIVITY ? request.referenceId() : null;
        ChatMessage saved = repository.save(new ChatMessage(
                groupId, sender.userId(), senderUsername,
                request.type(), content, eventId, request.referenceId(), metadataJson, clock.instant()));
        MessageResponse response = MessageResponse.from(saved);

        if (cache != null) {
            cache.appendRecentMessage(groupId, response);
        }
        return new ActivityResult(response, true);
    }

    /**
     * Saves a line written by the app itself ("Asha started a call"). There's no user request behind it, so
     * nobody's membership is checked. Returns empty if this event's line was already saved.
     */
    public Optional<MessageResponse> recordSystemLine(UUID groupId, UUID userId, String name, String content,
                                                      UUID sourceEventId) {
        if (repository.findByGroupIdAndMessageTypeAndReferenceId(
                groupId, MessageType.SYSTEM, sourceEventId).isPresent()) {
            return Optional.empty();
        }
        MessageResponse response = MessageResponse.from(repository.save(new ChatMessage(
                groupId, userId, name, MessageType.SYSTEM, content, null, sourceEventId, null, clock.instant())));
        if (cache != null) {
            cache.appendRecentMessage(groupId, response);
        }
        return Optional.of(response);
    }

    private String serializeMetadata(Map<String, Object> metadata) {
        if (metadata == null || metadata.isEmpty()) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(metadata);
        } catch (JsonProcessingException exception) {
            throw new ChatException(HttpStatus.BAD_REQUEST, "INVALID_METADATA",
                    "Activity metadata could not be serialized", exception);
        }
    }

    /**
     * Cursor-paginated group chat history ordered oldest-first by server-generated sequence ID.
     * - No cursor: returns latest {@code limit} messages (served from Valkey recent cache when available).
     * - afterId: returns up to {@code limit} messages with id &gt; afterId (reconnect catch-up, no gaps/dupes).
     * - beforeId: returns up to {@code limit} messages with id &lt; beforeId (scroll back to older messages).
     */
    public MessagePageResponse history(UUID groupId, Long afterId, Long beforeId,
                                       Integer limitParam, AuthenticatedUser user) {
        if (afterId != null && beforeId != null) {
            throw new ChatException(HttpStatus.BAD_REQUEST, "INVALID_PAGINATION",
                    "Specify either afterId or beforeId, not both");
        }
        int limit = limitParam == null ? defaultLimit : limitParam;
        if (limit < 1 || limit > maximumPageSize) {
            throw new ChatException(HttpStatus.BAD_REQUEST, "INVALID_PAGINATION",
                    "Limit must be between 1 and " + maximumPageSize);
        }
        if ((afterId != null && afterId < 0) || (beforeId != null && beforeId <= 0)) {
            throw new ChatException(HttpStatus.BAD_REQUEST, "INVALID_PAGINATION",
                    "Cursor IDs must be valid positive numbers (or 0 for afterId)");
        }

        groupAccessService.requireMember(groupId, user);

        List<MessageResponse> messages;
        boolean hasMore;

        if (afterId != null) {
            List<ChatMessage> rows = repository.findByGroupIdAndIdGreaterThanOrderByIdAsc(
                    groupId, afterId, PageRequest.of(0, limit + 1));
            hasMore = rows.size() > limit;
            List<ChatMessage> slice = hasMore ? rows.subList(0, limit) : rows;
            messages = slice.stream().map(MessageResponse::from).toList();
            messages = hydratePollsAndUsernames(messages, user, groupId);
        } else if (beforeId != null) {
            List<ChatMessage> rows = repository.findByGroupIdAndIdLessThanOrderByIdDesc(
                    groupId, beforeId, PageRequest.of(0, limit + 1));
            hasMore = rows.size() > limit;
            List<ChatMessage> slice = new ArrayList<>(hasMore ? rows.subList(0, limit) : rows);
            Collections.reverse(slice);
            messages = slice.stream().map(MessageResponse::from).toList();
            messages = hydratePollsAndUsernames(messages, user, groupId);
        } else {
            Optional<MessagePageResponse> cachedPage = tryLatestFromCache(groupId, limit, user);
            if (cachedPage.isPresent()) {
                return cachedPage.get();
            }
            List<ChatMessage> rows = repository.findByGroupIdOrderByIdDesc(
                    groupId, PageRequest.of(0, limit + 1));
            hasMore = rows.size() > limit;
            List<ChatMessage> slice = new ArrayList<>(hasMore ? rows.subList(0, limit) : rows);
            Collections.reverse(slice);
            messages = slice.stream().map(MessageResponse::from).toList();
            messages = hydratePollsAndUsernames(messages, user, groupId);
            if (cache != null && (limit >= cache.recentMessagesLimit() || !hasMore)) {
                // Only cache when we hold either the full history or the full recent tail window.
                cache.putRecentMessages(groupId, messages);
            }
        }

        Long oldestId = messages.isEmpty() ? null : messages.getFirst().id();
        Long newestId = messages.isEmpty() ? null : messages.getLast().id();
        return new MessagePageResponse(messages, oldestId, newestId, limit, hasMore);
    }

    /**
     * Returns the latest message preview for each requested group the caller belongs to.
     * Groups the caller does not belong to are omitted without leaking whether messages exist.
     */
    public List<ChatSummaryResponse> summaries(List<UUID> requestedGroupIds, AuthenticatedUser user) {
        if (requestedGroupIds == null || requestedGroupIds.isEmpty()) {
            return List.of();
        }
        Set<UUID> authorized = new LinkedHashSet<>();
        for (UUID groupId : requestedGroupIds) {
            if (groupId != null && groupAccessService.isMember(groupId, user)) {
                authorized.add(groupId);
            }
        }
        if (authorized.isEmpty()) {
            return List.of();
        }
        Map<UUID, MessageResponse> latestByGroup = new java.util.HashMap<>();
        List<UUID> cacheMisses = new ArrayList<>();
        for (UUID groupId : authorized) {
            Optional<List<MessageResponse>> cached = cache == null ? Optional.empty() : cache.getRecentMessages(groupId);
            if (cached.isPresent() && !cached.get().isEmpty()) {
                latestByGroup.put(groupId, cached.get().getLast().withoutMyVote());
            } else {
                cacheMisses.add(groupId);
            }
        }
        if (!cacheMisses.isEmpty()) {
            for (ChatMessage message : repository.findLatestByGroupIds(cacheMisses)) {
                latestByGroup.put(message.getGroupId(), MessageResponse.from(message));
            }
        }
        List<ChatSummaryResponse> result = new ArrayList<>(authorized.size());
        for (UUID groupId : authorized) {
            result.add(new ChatSummaryResponse(groupId, latestByGroup.get(groupId)));
        }
        return result;
    }

    private Optional<MessagePageResponse> tryLatestFromCache(UUID groupId, int limit, AuthenticatedUser user) {
        if (cache == null || limit > cache.recentMessagesLimit()) {
            return Optional.empty();
        }
        Optional<List<MessageResponse>> cachedOpt = cache.getRecentMessages(groupId);
        if (cachedOpt.isEmpty()) {
            return Optional.empty();
        }
        List<MessageResponse> cached = cachedOpt.get();
        boolean hasMore;
        List<MessageResponse> slice;
        if (cached.size() > limit) {
            hasMore = true;
            slice = new ArrayList<>(cached.subList(cached.size() - limit, cached.size()));
        } else if (cached.size() == cache.recentMessagesLimit()) {
            // We might have older rows in PostgreSQL beyond the cache window.
            hasMore = true;
            slice = new ArrayList<>(cached);
        } else {
            hasMore = false;
            slice = new ArrayList<>(cached);
        }
        // Always hydrate live poll counts and calling user's own vote so myVote never leaks across users.
        List<MessageResponse> hydrated = hydratePollsFromResponses(slice, user);
        Long oldestId = hydrated.isEmpty() ? null : hydrated.getFirst().id();
        Long newestId = hydrated.isEmpty() ? null : hydrated.getLast().id();
        return Optional.of(new MessagePageResponse(hydrated, oldestId, newestId, limit, hasMore));
    }

    private List<MessageResponse> hydratePollsAndUsernames(List<MessageResponse> base,
                                                           AuthenticatedUser user,
                                                           UUID groupId) {
        if (base.isEmpty()) {
            return base;
        }
        Set<UUID> eventIds = new LinkedHashSet<>();
        for (MessageResponse message : base) {
            if (message.messageType() == MessageType.EVENT_POLL && message.poll() != null) {
                eventIds.add(message.poll().eventId());
            }
        }
        // When built from ChatMessage entities, pull eventIds from repository entities directly.
        if (eventIds.isEmpty()) {
            List<Long> pollMessageIds = base.stream()
                    .filter(m -> m.messageType() == MessageType.EVENT_POLL)
                    .map(MessageResponse::id)
                    .toList();
            if (!pollMessageIds.isEmpty() && pollService != null) {
                Map<Long, UUID> eventByMsgId = new java.util.HashMap<>();
                for (ChatMessage entity : repository.findAllById(pollMessageIds)) {
                    if (entity.getEventId() != null) {
                        eventByMsgId.put(entity.getId(), entity.getEventId());
                        eventIds.add(entity.getEventId());
                    }
                }
                Map<UUID, PollDetailsResponse> polls = pollService.hydratePolls(eventIds, user);
                return base.stream().map(m -> {
                    if (m.messageType() == MessageType.EVENT_POLL) {
                        UUID eventId = eventByMsgId.get(m.id());
                        PollDetailsResponse poll = eventId != null ? polls.get(eventId) : null;
                        return m.withPoll(poll);
                    }
                    return m;
                }).toList();
            }
        }
        return base;
    }

    private List<MessageResponse> hydratePollsFromResponses(List<MessageResponse> cached, AuthenticatedUser user) {
        if (cached.isEmpty() || pollService == null) {
            return cached;
        }
        Set<UUID> eventIds = new LinkedHashSet<>();
        for (MessageResponse message : cached) {
            if (message.messageType() == MessageType.EVENT_POLL && message.poll() != null) {
                eventIds.add(message.poll().eventId());
            }
        }
        if (eventIds.isEmpty()) {
            return cached;
        }
        Map<UUID, PollDetailsResponse> polls = pollService.hydratePolls(eventIds, user);
        return cached.stream().map(m -> {
            if (m.messageType() == MessageType.EVENT_POLL && m.poll() != null) {
                PollDetailsResponse updated = polls.get(m.poll().eventId());
                if (updated != null) {
                    return m.withPoll(updated);
                }
            }
            return m;
        }).toList();
    }

    private String validateContent(String content) {
        if (content == null || content.isBlank()) {
            throw new ChatException(HttpStatus.BAD_REQUEST, "EMPTY_MESSAGE", "Message content must not be empty");
        }
        if (content.length() > maximumMessageLength) {
            throw new ChatException(HttpStatus.BAD_REQUEST, "MESSAGE_TOO_LONG",
                    "Message content exceeds the maximum length of " + maximumMessageLength);
        }
        return content;
    }
}
