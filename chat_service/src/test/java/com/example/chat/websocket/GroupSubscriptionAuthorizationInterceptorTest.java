package com.example.chat.websocket;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doThrow;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.access.AccessDeniedException;

import com.example.chat.membership.GroupAccessService;
import com.example.chat.security.AuthenticatedUser;

@ExtendWith(MockitoExtension.class)
class GroupSubscriptionAuthorizationInterceptorTest {
    @Mock private GroupAccessService groupAccessService;
    @Mock private MessageChannel channel;

    @Test
    void authorizedMemberMaySubscribeToGroupTopic() {
        UUID groupId = UUID.randomUUID();
        AuthenticatedUser user = new AuthenticatedUser(UUID.randomUUID(), "token");
        GroupSubscriptionAuthorizationInterceptor interceptor =
                new GroupSubscriptionAuthorizationInterceptor(groupAccessService);
        Message<byte[]> message = frame(StompCommand.SUBSCRIBE, "/topic/groups/" + groupId, user);

        interceptor.preSend(message, channel);

        verify(groupAccessService).requireMember(groupId, user);
    }

    @Test
    void nonMemberCannotSubscribeToGroupTopic() {
        UUID groupId = UUID.randomUUID();
        AuthenticatedUser user = new AuthenticatedUser(UUID.randomUUID(), "token");
        GroupSubscriptionAuthorizationInterceptor interceptor =
                new GroupSubscriptionAuthorizationInterceptor(groupAccessService);
        doThrow(new AccessDeniedException("not a member")).when(groupAccessService).requireMember(groupId, user);

        assertThatThrownBy(() -> interceptor.preSend(
                frame(StompCommand.SUBSCRIBE, "/topic/groups/" + groupId, user), channel))
                .isInstanceOf(AccessDeniedException.class);
        verify(groupAccessService).requireMember(groupId, user);
    }

    @Test
    void clientCannotSubscribeOutsideGroupTopics() {
        GroupSubscriptionAuthorizationInterceptor interceptor =
                new GroupSubscriptionAuthorizationInterceptor(groupAccessService);

        assertThatThrownBy(() -> interceptor.preSend(
                frame(StompCommand.SUBSCRIBE, "/topic/private", new AuthenticatedUser(UUID.randomUUID(), "token")),
                channel)).isInstanceOf(AccessDeniedException.class);
        verify(groupAccessService, never()).requireMember(org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any());
    }

    @Test
    void typingTopicChecksMembershipAndAllowsAuthorizedMember() {
        UUID groupId = UUID.randomUUID();
        AuthenticatedUser member = new AuthenticatedUser(UUID.randomUUID(), "token");
        AuthenticatedUser outsider = new AuthenticatedUser(UUID.randomUUID(), "token2");
        GroupSubscriptionAuthorizationInterceptor interceptor =
                new GroupSubscriptionAuthorizationInterceptor(groupAccessService);

        interceptor.preSend(frame(StompCommand.SUBSCRIBE, "/topic/groups/" + groupId + "/typing", member), channel);
        verify(groupAccessService).requireMember(groupId, member);

        interceptor.preSend(frame(StompCommand.SEND, "/app/groups/" + groupId + "/typing", member), channel);

        doThrow(new AccessDeniedException("not a member")).when(groupAccessService).requireMember(groupId, outsider);
        assertThatThrownBy(() -> interceptor.preSend(
                frame(StompCommand.SUBSCRIBE, "/topic/groups/" + groupId + "/typing", outsider), channel))
                .isInstanceOf(AccessDeniedException.class);

        // Legacy chat.typing path stays rejected.
        assertThatThrownBy(() -> interceptor.preSend(
                frame(StompCommand.SEND, "/app/groups/" + groupId + "/chat.typing", member), channel))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void authenticatedMemberMaySubscribeToAckQueue() {
        GroupSubscriptionAuthorizationInterceptor interceptor =
                new GroupSubscriptionAuthorizationInterceptor(groupAccessService);
        interceptor.preSend(frame(StompCommand.SUBSCRIBE, "/user/queue/acks",
                new AuthenticatedUser(UUID.randomUUID(), "token")), channel);
        assertThatThrownBy(() -> interceptor.preSend(
                frame(StompCommand.SUBSCRIBE, "/user/queue/acks", null), channel))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void onlyAnAuthenticatedUserMaySendPresence() {
        GroupSubscriptionAuthorizationInterceptor interceptor =
                new GroupSubscriptionAuthorizationInterceptor(groupAccessService);

        interceptor.preSend(frame(StompCommand.SEND, "/app/presence",
                new AuthenticatedUser(UUID.randomUUID(), "token")), channel);
        assertThatThrownBy(() -> interceptor.preSend(
                frame(StompCommand.SEND, "/app/presence", null), channel))
                .isInstanceOf(AccessDeniedException.class);
    }

    private static Message<byte[]> frame(StompCommand command, String destination, AuthenticatedUser user) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(command);
        accessor.setDestination(destination);
        accessor.setUser(user);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }
}
