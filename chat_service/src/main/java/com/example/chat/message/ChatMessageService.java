package com.example.chat.message;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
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
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.chat.attachment.AttachmentResponse;
import com.example.chat.attachment.ChatMessageAttachment;
import com.example.chat.attachment.ChatMessageAttachmentRepository;
import com.example.chat.attachment.MediaMetadataClient;
import com.example.chat.cache.ChatCacheService;
import com.example.chat.exception.ChatException;
import com.example.chat.membership.GroupAccessService;
import com.example.chat.poll.EventPollService;
import com.example.chat.receipt.ChatGroupReadState;
import com.example.chat.receipt.ChatGroupReadStateRepository;
import com.example.chat.security.AuthenticatedUser;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

@Service
public class ChatMessageService {
    private static final int MAX_ATTACHMENTS_PER_MESSAGE = 5;
    private static final int MAX_SEARCH_GROUPS = 50;
    private static final int MAX_SEARCH_LIMIT = 50;

    private final ChatMessageRepository repository;
    private final GroupAccessService groupAccessService;
    private final ChatCacheService cache;
    private final EventPollService pollService;
    private final ChatMessageAttachmentRepository attachmentRepository;
    private final MediaMetadataClient mediaMetadataClient;
    private final ChatGroupReadStateRepository readStateRepository;
    private final Clock clock;
    private final int maximumMessageLength;
    private final int defaultLimit;
    private final int maximumPageSize;

    private final ObjectMapper objectMapper = new ObjectMapper();

    public ChatMessageService(ChatMessageRepository repository,
                              GroupAccessService groupAccessService,
                              Clock clock,
                              int maximumMessageLength,
                              int maximumPageSize) {
        this(repository, groupAccessService, null, null, null, null, clock, maximumMessageLength, 50, maximumPageSize);
    }

    public ChatMessageService(ChatMessageRepository repository,
                              GroupAccessService groupAccessService,
                              ChatCacheService cache,
                              EventPollService pollService,
                              Clock clock,
                              int maximumMessageLength,
                              int defaultLimit,
                              int maximumPageSize) {
        this(repository, groupAccessService, cache, pollService, null, null,
                clock, maximumMessageLength, defaultLimit, maximumPageSize);
    }

    public ChatMessageService(ChatMessageRepository repository,
                              GroupAccessService groupAccessService,
                              ChatCacheService cache,
                              EventPollService pollService,
                              ChatMessageAttachmentRepository attachmentRepository,
                              MediaMetadataClient mediaMetadataClient,
                              Clock clock,
                              int maximumMessageLength,
                              int defaultLimit,
                              int maximumPageSize) {
        this(repository, groupAccessService, cache, pollService, attachmentRepository, mediaMetadataClient,
                null, clock, maximumMessageLength, defaultLimit, maximumPageSize);
    }

    @Autowired
    public ChatMessageService(ChatMessageRepository repository,
                              GroupAccessService groupAccessService,
                              @Autowired(required = false) ChatCacheService cache,
                              @Autowired(required = false) EventPollService pollService,
                              @Autowired(required = false) ChatMessageAttachmentRepository attachmentRepository,
                              @Autowired(required = false) MediaMetadataClient mediaMetadataClient,
                              @Autowired(required = false) ChatGroupReadStateRepository readStateRepository,
                              Clock clock,
                              @Value("${chat.message.max-length:2000}") int maximumMessageLength,
                              @Value("${chat.history.default-limit:50}") int defaultLimit,
                              @Value("${chat.history.max-page-size:100}") int maximumPageSize) {
        this.repository = repository;
        this.groupAccessService = groupAccessService;
        this.cache = cache;
        this.pollService = pollService;
        this.attachmentRepository = attachmentRepository;
        this.mediaMetadataClient = mediaMetadataClient;
        this.readStateRepository = readStateRepository;
        this.clock = clock;
        this.maximumMessageLength = maximumMessageLength;
        this.defaultLimit = defaultLimit;
        this.maximumPageSize = maximumPageSize;
    }

    /** Result of publishing a structured activity message (idempotent on groupId + type + referenceId). */
    public record ActivityResult(MessageResponse message, boolean created) {
    }

    /** Persists a plain text message in PostgreSQL before returning it for broadcast. */
    public MessageResponse send(UUID groupId, String content, AuthenticatedUser sender) {
        return send(groupId, new MessageRequest(content), sender);
    }

    /** Persists a text or attachment message with optional reply target and idempotent clientMessageId. */
    @Transactional
    public MessageResponse send(UUID groupId, MessageRequest request, AuthenticatedUser sender) {
        if (request == null) {
            throw new ChatException(HttpStatus.BAD_REQUEST, "EMPTY_MESSAGE", "Message request must not be empty");
        }
        List<UUID> attachmentIds = normalizeAttachmentIds(request.attachmentIds());
        boolean hasAttachments = !attachmentIds.isEmpty();
        String validContent = hasAttachments
                ? validateOptionalContent(request.content())
                : validateContent(request.content());

        groupAccessService.requireMember(groupId, sender);

        String clientMessageId = normalizeClientMessageId(request.clientMessageId());
        if (clientMessageId != null) {
            Optional<ChatMessage> existing = repository.findByGroupIdAndSenderIdAndClientMessageId(
                    groupId, sender.userId(), clientMessageId);
            if (existing.isPresent()) {
                return hydrateSingle(existing.get());
            }
        }

        ChatMessage replyTarget = null;
        Long replyToMessageId = request.replyToMessageId();
        if (replyToMessageId != null) {
            replyTarget = repository.findById(replyToMessageId)
                    .filter(m -> groupId.equals(m.getGroupId()))
                    .orElseThrow(() -> new ChatException(HttpStatus.BAD_REQUEST, "INVALID_REPLY_TARGET",
                            "Replied-to message was not found in this group"));
        }

        List<MediaMetadataClient.MediaMetadata> verifiedAttachments = List.of();
        if (hasAttachments) {
            if (mediaMetadataClient == null || attachmentRepository == null) {
                throw new ChatException(HttpStatus.SERVICE_UNAVAILABLE, "ATTACHMENTS_UNAVAILABLE",
                        "Attachments are not configured");
            }
            verifiedAttachments = new ArrayList<>(attachmentIds.size());
            for (UUID mediaId : attachmentIds) {
                MediaMetadataClient.MediaMetadata metadata =
                        mediaMetadataClient.fetchMetadata(mediaId, sender.accessToken());
                if (metadata.groupId() == null || !groupId.equals(metadata.groupId())) {
                    throw new ChatException(HttpStatus.FORBIDDEN, "ATTACHMENT_GROUP_MISMATCH",
                            "Attachment does not belong to this group");
                }
                verifiedAttachments.add(metadata);
            }
        }

        String senderUsername = groupAccessService.resolveUsername(
                groupId, sender.userId(), sender.resolvedDisplayName(), sender.accessToken());

        MessageType type = hasAttachments ? MessageType.ATTACHMENT : MessageType.TEXT;
        String storedContent = validContent == null ? "" : validContent;
        ChatMessage saved = repository.save(new ChatMessage(
                groupId, sender.userId(), senderUsername, type, storedContent,
                null, null, null, clientMessageId, replyToMessageId, clock.instant()));

        List<AttachmentResponse> savedAttachments = new ArrayList<>(verifiedAttachments.size());
        for (MediaMetadataClient.MediaMetadata meta : verifiedAttachments) {
            ChatMessageAttachment entity = attachmentRepository.save(new ChatMessageAttachment(
                    saved.getId(), meta.id(), meta.contentType(), meta.fileSize(),
                    meta.fileName(), meta.hasThumbnail()));
            savedAttachments.add(entity.toResponse());
        }

        MessageResponse response = MessageResponse.from(
                saved, null, ReplyPreview.from(replyTarget), savedAttachments);

        if (cache != null) {
            cache.appendRecentMessage(groupId, response);
        }
        return response;
    }

    /** Edits a message's text content. Sender only; rejects deleted and non-editable message types. */
    @Transactional
    public MessageResponse editMessage(UUID groupId, Long messageId, String newContent, AuthenticatedUser sender) {
        String validContent = validateContent(newContent);
        groupAccessService.requireMember(groupId, sender);

        ChatMessage message = repository.findById(messageId)
                .filter(m -> groupId.equals(m.getGroupId()))
                .orElseThrow(() -> new ChatException(HttpStatus.NOT_FOUND, "MESSAGE_NOT_FOUND",
                        "Message was not found in this group"));

        if (!sender.userId().equals(message.getSenderId())) {
            throw new AccessDeniedException("Only the sender can edit this message");
        }
        if (message.isDeleted()) {
            throw new ChatException(HttpStatus.CONFLICT, "MESSAGE_DELETED",
                    "Deleted messages cannot be edited");
        }
        if (message.getMessageType() != MessageType.TEXT && message.getMessageType() != MessageType.ATTACHMENT) {
            throw new ChatException(HttpStatus.BAD_REQUEST, "MESSAGE_NOT_EDITABLE",
                    "This message type cannot be edited");
        }

        message.edit(validContent, clock.instant());
        ChatMessage saved = repository.save(message);
        if (cache != null) {
            cache.evictRecentMessages(groupId);
        }
        return hydrateSingle(saved);
    }

    /** Soft-deletes a message as a tombstone. Sender only. */
    @Transactional
    public MessageResponse deleteMessage(UUID groupId, Long messageId, AuthenticatedUser requester) {
        groupAccessService.requireMember(groupId, requester);

        ChatMessage message = repository.findById(messageId)
                .filter(m -> groupId.equals(m.getGroupId()))
                .orElseThrow(() -> new ChatException(HttpStatus.NOT_FOUND, "MESSAGE_NOT_FOUND",
                        "Message was not found in this group"));

        if (!requester.userId().equals(message.getSenderId())) {
            throw new AccessDeniedException("Only the sender can delete this message");
        }
        if (!message.isDeleted()) {
            message.softDelete(requester.userId(), clock.instant());
            message = repository.save(message);
            if (cache != null) {
                cache.evictRecentMessages(groupId);
            }
        }
        return MessageResponse.from(message);
    }

    public static final String EXPENSE_DELETED_TEXT = "This expense was deleted.";
    private static final String EXPENSE_DELETED_METADATA = "{\"expenseDeleted\":true}";

    /**
     * Expense-service deleted an expense: its EXPENSE_ACTIVITY card in the group stays, showing
     * {@link #EXPENSE_DELETED_TEXT} instead of the title, amount and payer. Returns the updated card
     * to broadcast, or empty when the group has no card for that expense, the sender already
     * deleted the card, or it was already marked (an event read twice changes nothing).
     */
    @Transactional
    public Optional<MessageResponse> markExpenseDeleted(UUID groupId, UUID expenseId) {
        Optional<ChatMessage> found = repository.findByGroupIdAndMessageTypeAndReferenceId(
                groupId, MessageType.EXPENSE_ACTIVITY, expenseId);
        if (found.isEmpty() || found.get().isDeleted()
                || EXPENSE_DELETED_METADATA.equals(found.get().getMetadata())) {
            return Optional.empty();
        }
        ChatMessage card = found.get();
        card.markExpenseDeleted(EXPENSE_DELETED_TEXT, EXPENSE_DELETED_METADATA);
        ChatMessage saved = repository.save(card);
        if (cache != null) {
            cache.evictRecentMessages(groupId);
        }
        return Optional.of(hydrateSingle(saved));
    }

    /** Soft-deletes a message during platform moderation action. */
    @Transactional
    public Optional<MessageResponse> softDeleteByModerator(UUID groupId, Long messageId, AuthenticatedUser moderator) {
        if (moderator == null || !moderator.isAdmin()) {
            throw new AccessDeniedException("Moderator privileges are required");
        }
        Optional<ChatMessage> found = repository.findById(messageId)
                .filter(m -> groupId.equals(m.getGroupId()));
        if (found.isEmpty()) {
            return Optional.empty();
        }
        ChatMessage message = found.get();
        if (!message.isDeleted()) {
            message.softDelete(moderator.userId(), clock.instant());
            message = repository.save(message);
            if (cache != null) {
                cache.evictRecentMessages(groupId);
            }
        }
        return Optional.of(MessageResponse.from(message));
    }

    /**
     * Full-text searches non-deleted messages across groups the caller is authorized to access.
     * Every requested group ID is checked via {@link GroupAccessService#isMember}.
     */
    @Transactional(readOnly = true)
    public List<MessageResponse> search(String query, List<UUID> requestedGroupIds,
                                        Integer limitParam, Integer offsetParam, AuthenticatedUser user) {
        if (query == null || query.isBlank()) {
            throw new ChatException(HttpStatus.BAD_REQUEST, "EMPTY_SEARCH_QUERY",
                    "Search query must not be empty");
        }
        String trimmedQuery = query.trim();
        if (trimmedQuery.length() > 200) {
            throw new ChatException(HttpStatus.BAD_REQUEST, "SEARCH_QUERY_TOO_LONG",
                    "Search query must not exceed 200 characters");
        }
        if (requestedGroupIds == null || requestedGroupIds.isEmpty()) {
            throw new ChatException(HttpStatus.BAD_REQUEST, "MISSING_GROUP_IDS",
                    "At least one groupId is required for search");
        }
        if (requestedGroupIds.size() > MAX_SEARCH_GROUPS) {
            throw new ChatException(HttpStatus.BAD_REQUEST, "TOO_MANY_GROUPS",
                    "Cannot search more than " + MAX_SEARCH_GROUPS + " groups at once");
        }
        int limit = limitParam == null ? 20 : Math.min(Math.max(limitParam, 1), MAX_SEARCH_LIMIT);
        int offset = offsetParam == null ? 0 : Math.max(offsetParam, 0);

        Set<UUID> authorized = new LinkedHashSet<>();
        for (UUID groupId : requestedGroupIds) {
            if (groupId != null && groupAccessService.isMember(groupId, user)) {
                authorized.add(groupId);
            }
        }
        if (authorized.isEmpty()) {
            if (requestedGroupIds.size() == 1) {
                throw new AccessDeniedException("You are not authorized to search this group");
            }
            return List.of();
        }
        List<ChatMessage> rows = repository.searchInGroups(authorized, trimmedQuery, limit, offset);
        List<MessageResponse> base = rows.stream().map(MessageResponse::from).toList();
        return hydrateRepliesAndAttachments(base);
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

    /**
     * Cursor-paginated group chat history ordered oldest-first by server-generated sequence ID.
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
            messages = hydrateRepliesAndAttachments(slice.stream().map(MessageResponse::from).toList());
            messages = hydratePollsAndUsernames(messages, user, groupId);
        } else if (beforeId != null) {
            List<ChatMessage> rows = repository.findByGroupIdAndIdLessThanOrderByIdDesc(
                    groupId, beforeId, PageRequest.of(0, limit + 1));
            hasMore = rows.size() > limit;
            List<ChatMessage> slice = new ArrayList<>(hasMore ? rows.subList(0, limit) : rows);
            Collections.reverse(slice);
            messages = hydrateRepliesAndAttachments(slice.stream().map(MessageResponse::from).toList());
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
            messages = hydrateRepliesAndAttachments(slice.stream().map(MessageResponse::from).toList());
            messages = hydratePollsAndUsernames(messages, user, groupId);
            if (cache != null && (limit >= cache.recentMessagesLimit() || !hasMore)) {
                cache.putRecentMessages(groupId, messages);
            }
        }

        Long oldestId = messages.isEmpty() ? null : messages.getFirst().id();
        Long newestId = messages.isEmpty() ? null : messages.getLast().id();
        return new MessagePageResponse(messages, oldestId, newestId, limit, hasMore);
    }

    /**
     * Returns the latest message preview for each requested group the caller belongs to.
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
        Map<UUID, MessageResponse> latestByGroup = new HashMap<>();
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
            List<MessageResponse> fetched = hydrateRepliesAndAttachments(
                    repository.findLatestByGroupIds(cacheMisses).stream()
                            .map(MessageResponse::from)
                            .toList());
            for (MessageResponse message : fetched) {
                latestByGroup.put(message.groupId(), message);
            }
        }
        Map<UUID, Long> lastReadByGroup = new HashMap<>();
        if (readStateRepository != null) {
            for (ChatGroupReadState state : readStateRepository.findByUserIdAndGroupIdIn(user.userId(), authorized)) {
                lastReadByGroup.put(state.getGroupId(), state.getLastReadMessageId());
            }
        }
        Map<UUID, Long> unreadByGroup = new HashMap<>();
        for (ChatMessageRepository.UnreadGroupCount row : repository.countUnreadByGroupIds(user.userId(), authorized)) {
            unreadByGroup.put(row.getGroupId(), row.getUnreadCount());
        }
        List<ChatSummaryResponse> result = new ArrayList<>(authorized.size());
        for (UUID groupId : authorized) {
            result.add(new ChatSummaryResponse(
                    groupId,
                    latestByGroup.get(groupId),
                    unreadByGroup.getOrDefault(groupId, 0L),
                    lastReadByGroup.getOrDefault(groupId, 0L)));
        }
        return result;
    }

    private MessageResponse hydrateSingle(ChatMessage message) {
        List<MessageResponse> hydrated = hydrateRepliesAndAttachments(List.of(MessageResponse.from(message)));
        return hydrated.getFirst();
    }

    private List<MessageResponse> hydrateRepliesAndAttachments(List<MessageResponse> base) {
        if (base.isEmpty()) {
            return base;
        }
        Set<Long> replyIds = new LinkedHashSet<>();
        List<Long> nonDeletedMessageIds = new ArrayList<>();
        for (MessageResponse m : base) {
            if (m.replyToMessageId() != null) {
                replyIds.add(m.replyToMessageId());
            }
            if (!m.deleted()) {
                nonDeletedMessageIds.add(m.id());
            }
        }

        Map<Long, ReplyPreview> previews = Map.of();
        if (!replyIds.isEmpty()) {
            previews = new HashMap<>();
            for (ChatMessage target : repository.findAllById(replyIds)) {
                previews.put(target.getId(), ReplyPreview.from(target));
            }
        }

        Map<Long, List<AttachmentResponse>> attachmentsByMsg = Map.of();
        if (attachmentRepository != null && !nonDeletedMessageIds.isEmpty()) {
            attachmentsByMsg = new HashMap<>();
            for (ChatMessageAttachment att : attachmentRepository.findByMessageIdInOrderByIdAsc(nonDeletedMessageIds)) {
                attachmentsByMsg.computeIfAbsent(att.getMessageId(), ignored -> new ArrayList<>())
                        .add(att.toResponse());
            }
        }

        Map<Long, ReplyPreview> finalPreviews = previews;
        Map<Long, List<AttachmentResponse>> finalAttachments = attachmentsByMsg;
        return base.stream().map(m -> {
            MessageResponse updated = m;
            if (m.replyToMessageId() != null && finalPreviews.containsKey(m.replyToMessageId())) {
                updated = updated.withReplyTo(finalPreviews.get(m.replyToMessageId()));
            }
            List<AttachmentResponse> att = finalAttachments.get(m.id());
            if (att != null && !att.isEmpty() && !m.deleted()) {
                updated = updated.withAttachments(att);
            }
            return updated;
        }).toList();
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
            hasMore = true;
            slice = new ArrayList<>(cached);
        } else {
            hasMore = false;
            slice = new ArrayList<>(cached);
        }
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
        if (eventIds.isEmpty()) {
            List<Long> pollMessageIds = base.stream()
                    .filter(m -> m.messageType() == MessageType.EVENT_POLL && !m.deleted())
                    .map(MessageResponse::id)
                    .toList();
            if (!pollMessageIds.isEmpty() && pollService != null) {
                Map<Long, UUID> eventByMsgId = new HashMap<>();
                for (ChatMessage entity : repository.findAllById(pollMessageIds)) {
                    if (entity.getEventId() != null) {
                        eventByMsgId.put(entity.getId(), entity.getEventId());
                        eventIds.add(entity.getEventId());
                    }
                }
                Map<UUID, PollDetailsResponse> polls = pollService.hydratePolls(eventIds, user);
                return base.stream().map(m -> {
                    if (m.messageType() == MessageType.EVENT_POLL && !m.deleted()) {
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
            if (message.messageType() == MessageType.EVENT_POLL && !message.deleted() && message.poll() != null) {
                eventIds.add(message.poll().eventId());
            }
        }
        if (eventIds.isEmpty()) {
            return cached;
        }
        Map<UUID, PollDetailsResponse> polls = pollService.hydratePolls(eventIds, user);
        return cached.stream().map(m -> {
            if (m.messageType() == MessageType.EVENT_POLL && !m.deleted() && m.poll() != null) {
                PollDetailsResponse updated = polls.get(m.poll().eventId());
                if (updated != null) {
                    return m.withPoll(updated);
                }
            }
            return m;
        }).toList();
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

    private List<UUID> normalizeAttachmentIds(List<UUID> attachmentIds) {
        if (attachmentIds == null || attachmentIds.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<UUID> unique = new LinkedHashSet<>();
        for (UUID id : attachmentIds) {
            if (id != null) {
                unique.add(id);
            }
        }
        if (unique.size() > MAX_ATTACHMENTS_PER_MESSAGE) {
            throw new ChatException(HttpStatus.BAD_REQUEST, "TOO_MANY_ATTACHMENTS",
                    "A message can have at most " + MAX_ATTACHMENTS_PER_MESSAGE + " attachments");
        }
        return List.copyOf(unique);
    }

    private String normalizeClientMessageId(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.length() > 64 ? trimmed.substring(0, 64) : trimmed;
    }

    private String validateOptionalContent(String content) {
        if (content == null || content.isBlank()) {
            return "";
        }
        if (content.length() > maximumMessageLength) {
            throw new ChatException(HttpStatus.BAD_REQUEST, "MESSAGE_TOO_LONG",
                    "Message content exceeds the maximum length of " + maximumMessageLength);
        }
        return content;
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
