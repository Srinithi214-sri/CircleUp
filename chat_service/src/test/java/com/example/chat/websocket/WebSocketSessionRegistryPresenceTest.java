package com.example.chat.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.messaging.SessionDisconnectEvent;
import org.springframework.web.socket.messaging.SessionUnsubscribeEvent;

class WebSocketSessionRegistryPresenceTest {

    @Test
    void tracksActiveUsersAcrossSubscriptionsAndUnsubscribes() {
        UUID groupA = UUID.randomUUID();
        UUID groupB = UUID.randomUUID();
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        WebSocketSessionRegistry registry = new WebSocketSessionRegistry();
        WebSocketPresenceEventListener listener = new WebSocketPresenceEventListener(registry);

        registry.registerSubscription("s-alice", "sub-1", groupA, alice);
        registry.registerSubscription("s-bob", "sub-2", groupB, bob);

        assertThat(registry.activeUserIdsInGroup(groupA)).containsExactly(alice);
        assertThat(registry.activeUserIdsInGroup(groupB)).containsExactly(bob);

        // Second subscription to same group keeps alice active until both are gone.
        registry.registerSubscription("s-alice", "sub-dup", groupA, alice);
        StompHeaderAccessor unsub1 = StompHeaderAccessor.create(StompCommand.UNSUBSCRIBE);
        unsub1.setSessionId("s-alice");
        unsub1.setSubscriptionId("sub-1");
        listener.onUnsubscribe(new SessionUnsubscribeEvent(
                this, MessageBuilder.createMessage(new byte[0], unsub1.getMessageHeaders())));
        assertThat(registry.activeUserIdsInGroup(groupA)).containsExactly(alice);

        StompHeaderAccessor unsub2 = StompHeaderAccessor.create(StompCommand.UNSUBSCRIBE);
        unsub2.setSessionId("s-alice");
        unsub2.setSubscriptionId("sub-dup");
        listener.onUnsubscribe(new SessionUnsubscribeEvent(
                this, MessageBuilder.createMessage(new byte[0], unsub2.getMessageHeaders())));
        assertThat(registry.activeUserIdsInGroup(groupA)).isEmpty();
    }

    @Test
    void aHiddenTabDoesNotCountAsReading() {
        UUID group = UUID.randomUUID();
        UUID alice = UUID.randomUUID();
        WebSocketSessionRegistry registry = new WebSocketSessionRegistry();
        for (String id : new String[] {"tab-1", "tab-2"}) {
            WebSocketSession session = mock(WebSocketSession.class);
            when(session.getId()).thenReturn(id);
            registry.registerSession(session);
            registry.registerSubscription(id, "sub", group, alice);
        }

        registry.setVisible("tab-1", false);
        assertThat(registry.activeUserIdsInGroup(group)).containsExactly(alice); // still on screen in tab 2

        registry.setVisible("tab-2", false);
        assertThat(registry.activeUserIdsInGroup(group)).isEmpty();

        registry.setVisible("tab-1", true);
        assertThat(registry.activeUserIdsInGroup(group)).containsExactly(alice);
    }

    @Test
    void clearsActivePresenceOnDisconnect() {
        UUID groupA = UUID.randomUUID();
        UUID alice = UUID.randomUUID();
        WebSocketSessionRegistry registry = new WebSocketSessionRegistry();
        WebSocketPresenceEventListener listener = new WebSocketPresenceEventListener(registry);

        registry.registerSubscription("s1", "sub-1", groupA, alice);

        listener.onDisconnect(new SessionDisconnectEvent(
                this, MessageBuilder.createMessage(new byte[0],
                StompHeaderAccessor.create(StompCommand.DISCONNECT).getMessageHeaders()),
                "s1", CloseStatus.GOING_AWAY));

        assertThat(registry.activeUserIdsInGroup(groupA)).isEmpty();
    }
}
