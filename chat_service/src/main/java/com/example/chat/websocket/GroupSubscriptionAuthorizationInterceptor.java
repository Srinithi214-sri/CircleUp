package com.example.chat.websocket;

import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

import com.example.chat.membership.GroupAccessService;
import com.example.chat.security.AuthenticatedUser;

/** Allows clients to subscribe only to authorized group topics, typing topics, and user queues. */
@Component
public class GroupSubscriptionAuthorizationInterceptor implements ChannelInterceptor {
    private static final Pattern GROUP_TOPIC = Pattern.compile("^/topic/groups/([0-9a-fA-F-]{36})$");
    private static final Pattern GROUP_TYPING_TOPIC =
            Pattern.compile("^/topic/groups/([0-9a-fA-F-]{36})/typing$");
    private static final Pattern GROUP_SEND = Pattern.compile("^/app/groups/([0-9a-fA-F-]{36})/chat\\.send$");
    private static final Pattern GROUP_TYPING_SEND =
            Pattern.compile("^/app/groups/([0-9a-fA-F-]{36})/typing$");
    private static final Pattern POLL_VOTE_SEND =
            Pattern.compile("^/app/groups/([0-9a-fA-F-]{36})/polls/[0-9a-fA-F-]{36}/vote$");
    private static final String PRESENCE_SEND = "/app/presence";
    private static final String USER_ERROR_QUEUE = "/user/queue/errors";
    private static final String USER_ACK_QUEUE = "/user/queue/acks";
    private static final String USER_SUMMARY_QUEUE = "/user/queue/summaries";

    private final GroupAccessService groupAccessService;
    private final WebSocketSessionRegistry sessionRegistry;

    public GroupSubscriptionAuthorizationInterceptor(GroupAccessService groupAccessService) {
        this(groupAccessService, null);
    }

    @Autowired
    public GroupSubscriptionAuthorizationInterceptor(GroupAccessService groupAccessService,
                                                     @Autowired(required = false)
                                                     WebSocketSessionRegistry sessionRegistry) {
        this.groupAccessService = groupAccessService;
        this.sessionRegistry = sessionRegistry;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        if (accessor == null) {
            throw new AccessDeniedException("A valid STOMP frame is required");
        }
        if (accessor.getCommand() == StompCommand.SUBSCRIBE) {
            String destination = accessor.getDestination();
            if (USER_ERROR_QUEUE.equals(destination)
                    || USER_ACK_QUEUE.equals(destination)
                    || USER_SUMMARY_QUEUE.equals(destination)) {
                authenticatedUser(accessor);
                return message;
            }
            if (matches(GROUP_TYPING_TOPIC, destination)) {
                UUID groupId = groupId(GROUP_TYPING_TOPIC, destination);
                AuthenticatedUser user = authenticatedUser(accessor);
                groupAccessService.requireMember(groupId, user);
                return message;
            }
            UUID groupId = groupId(GROUP_TOPIC, destination);
            AuthenticatedUser user = authenticatedUser(accessor);
            groupAccessService.requireMember(groupId, user);
            if (sessionRegistry != null && accessor.getSessionId() != null) {
                sessionRegistry.registerSubscription(
                        accessor.getSessionId(), accessor.getSubscriptionId(), groupId, user.userId());
            }
        } else if (accessor.getCommand() == StompCommand.SEND) {
            String destination = accessor.getDestination();
            if (!matches(GROUP_SEND, destination)
                    && !matches(GROUP_TYPING_SEND, destination)
                    && !matches(POLL_VOTE_SEND, destination)
                    && !PRESENCE_SEND.equals(destination)) {
                throw new AccessDeniedException("Unsupported STOMP destination");
            }
            authenticatedUser(accessor);
        } else if (accessor.getCommand() == StompCommand.DISCONNECT && sessionRegistry != null) {
            sessionRegistry.removeSession(accessor.getSessionId());
        }
        return message;
    }

    private static boolean matches(Pattern pattern, String destination) {
        return destination != null && pattern.matcher(destination).matches();
    }

    private UUID groupId(Pattern pattern, String destination) {
        Matcher matcher = destination == null ? null : pattern.matcher(destination);
        if (matcher == null || !matcher.matches()) {
            throw new AccessDeniedException("Unsupported STOMP destination");
        }
        try {
            return UUID.fromString(matcher.group(1));
        } catch (IllegalArgumentException exception) {
            throw new AccessDeniedException("Group destination must contain a UUID");
        }
    }

    private AuthenticatedUser authenticatedUser(StompHeaderAccessor accessor) {
        if (accessor.getUser() instanceof AuthenticatedUser user) {
            return user;
        }
        throw new AccessDeniedException("A valid STOMP CONNECT is required");
    }
}
