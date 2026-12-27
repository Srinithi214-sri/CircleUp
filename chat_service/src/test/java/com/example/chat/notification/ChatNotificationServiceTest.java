package com.example.chat.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.example.chat.membership.GroupAccessService;
import com.example.chat.message.MessageResponse;
import com.example.chat.message.MessageType;
import com.example.chat.security.AuthenticatedUser;
import com.example.chat.websocket.WebSocketSessionRegistry;

@ExtendWith(MockitoExtension.class)
class ChatNotificationServiceTest {
    @Mock private GroupAccessService groupAccessService;
    @Mock private ChatNotificationClient notificationClient;

    @Test
    void notifiesOfflineAndOtherGroupMembersWhileSkippingSenderAndActiveViewers() {
        UUID groupA = UUID.randomUUID();
        UUID groupB = UUID.randomUUID();
        UUID alice = UUID.randomUUID();
        UUID bobActiveInA = UUID.randomUUID();
        UUID carolViewingB = UUID.randomUUID();
        UUID daveOffline = UUID.randomUUID();

        WebSocketSessionRegistry registry = new WebSocketSessionRegistry();
        registry.registerSubscription("s-bob", "sub-1", groupA, bobActiveInA);
        registry.registerSubscription("s-carol", "sub-2", groupB, carolViewingB);

        Map<String, String> members = new LinkedHashMap<>();
        members.put(alice.toString(), "Alice");
        members.put(bobActiveInA.toString(), "Bob");
        members.put(carolViewingB.toString(), "Carol");
        members.put(daveOffline.toString(), "Dave");
        when(groupAccessService.loadMemberNames(groupA, "jwt")).thenReturn(members);

        ChatNotificationService service = new ChatNotificationService(
                groupAccessService, registry, notificationClient, null);
        AuthenticatedUser sender = new AuthenticatedUser(alice, "Alice", "jwt");
        MessageResponse message = new MessageResponse(10L, groupA, alice, "Alice",
                MessageType.TEXT, "Dinner at 8?", Instant.now(), null);

        Set<UUID> recipients = service.dispatch(groupA, sender, message, registry.activeUserIdsInGroup(groupA));

        assertThat(recipients).containsExactlyInAnyOrder(carolViewingB, daveOffline);
        verify(notificationClient).notifyChatMessage(
                groupA, "Alice", "Dinner at 8?", recipients, "jwt");
    }

    @Test
    void skipsNotificationRpcWhenAllOtherMembersAreViewingTheGroup() {
        UUID groupA = UUID.randomUUID();
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();

        WebSocketSessionRegistry registry = new WebSocketSessionRegistry();
        registry.registerSubscription("s-bob", "sub-1", groupA, bob);
        when(groupAccessService.loadMemberNames(groupA, "jwt"))
                .thenReturn(Map.of(alice.toString(), "Alice", bob.toString(), "Bob"));

        ChatNotificationService service = new ChatNotificationService(
                groupAccessService, registry, notificationClient, null);
        MessageResponse message = new MessageResponse(10L, groupA, alice, "Alice",
                MessageType.TEXT, "Hello!", Instant.now(), null);

        Set<UUID> recipients = service.dispatch(
                groupA, new AuthenticatedUser(alice, "Alice", "jwt"), message, registry.activeUserIdsInGroup(groupA));

        assertThat(recipients).isEmpty();
        verifyNoInteractions(notificationClient);
    }

    @Test
    void truncatesLongPreviews() {
        String longText = "a".repeat(200);
        String preview = ChatNotificationService.truncatePreview(longText);
        assertThat(preview).hasSize(140).endsWith("…");
    }
}
