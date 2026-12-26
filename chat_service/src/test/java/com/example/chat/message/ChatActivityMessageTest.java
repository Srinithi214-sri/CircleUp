package com.example.chat.message;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.example.chat.exception.ChatException;
import com.example.chat.membership.GroupAccessService;
import com.example.chat.security.AuthenticatedUser;

@ExtendWith(MockitoExtension.class)
class ChatActivityMessageTest {
    @Mock private ChatMessageRepository repository;
    @Mock private GroupAccessService groupAccessService;

    private final Clock clock = Clock.fixed(Instant.parse("2026-12-26T08:00:00Z"), ZoneOffset.UTC);

    @Test
    void savesExpenseActivityWithStructuredMetadataAndIsIdempotent() {
        UUID groupId = UUID.randomUUID();
        UUID senderId = UUID.randomUUID();
        UUID expenseId = UUID.randomUUID();
        AuthenticatedUser sender = new AuthenticatedUser(senderId, "Ajay", "jwt");
        ChatMessageService service = new ChatMessageService(repository, groupAccessService, clock, 2000, 100);
        ActivityMessageRequest request = new ActivityMessageRequest(
                MessageType.EXPENSE_ACTIVITY,
                expenseId,
                "Cricket Tournament",
                Map.of("title", "Cricket Tournament", "amount", 1500, "paidByName", "Ajay"));

        when(repository.findByGroupIdAndMessageTypeAndReferenceId(
                groupId, MessageType.EXPENSE_ACTIVITY, expenseId)).thenReturn(Optional.empty());
        when(groupAccessService.resolveUsername(groupId, senderId, "Ajay", "jwt")).thenReturn("Ajay");
        when(repository.save(any(ChatMessage.class))).thenAnswer(inv -> inv.getArgument(0));

        ChatMessageService.ActivityResult created = service.recordActivity(groupId, request, sender);
        assertThat(created.created()).isTrue();
        assertThat(created.message().messageType()).isEqualTo(MessageType.EXPENSE_ACTIVITY);
        assertThat(created.message().referenceId()).isEqualTo(expenseId);
        assertThat(created.message().metadata()).containsEntry("paidByName", "Ajay").containsEntry("amount", 1500);

        ChatMessage stored = new ChatMessage(groupId, senderId, "Ajay", MessageType.EXPENSE_ACTIVITY,
                "Cricket Tournament", null, expenseId, "{\"title\":\"Cricket Tournament\"}", clock.instant());
        when(repository.findByGroupIdAndMessageTypeAndReferenceId(
                groupId, MessageType.EXPENSE_ACTIVITY, expenseId)).thenReturn(Optional.of(stored));

        ChatMessageService.ActivityResult replay = service.recordActivity(groupId, request, sender);
        assertThat(replay.created()).isFalse();
        verify(groupAccessService).resolveUsername(groupId, senderId, "Ajay", "jwt");
    }

    @Test
    void returnsExistingEventPollInsteadOfDuplicatingEventActivity() {
        UUID groupId = UUID.randomUUID();
        UUID senderId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        AuthenticatedUser sender = new AuthenticatedUser(senderId, "Ajay", "jwt");
        ChatMessageService service = new ChatMessageService(repository, groupAccessService, clock, 2000, 100);
        ChatMessage existingPoll = new ChatMessage(
                groupId, senderId, "Ajay", MessageType.EVENT_POLL, "Weekend Trek", eventId, clock.instant());

        when(repository.findByGroupIdAndMessageTypeAndReferenceId(
                groupId, MessageType.EVENT_ACTIVITY, eventId)).thenReturn(Optional.empty());
        when(repository.findByEventId(eventId)).thenReturn(Optional.of(existingPoll));

        ChatMessageService.ActivityResult result = service.recordActivity(
                groupId,
                new ActivityMessageRequest(MessageType.EVENT_ACTIVITY, eventId, "Weekend Trek", Map.of()),
                sender);

        assertThat(result.created()).isFalse();
        assertThat(result.message().messageType()).isEqualTo(MessageType.EVENT_POLL);
        verify(repository, never()).save(any());
    }

    @Test
    void rejectsNonActivityMessageTypes() {
        ChatMessageService service = new ChatMessageService(repository, groupAccessService, clock, 2000, 100);
        AuthenticatedUser sender = new AuthenticatedUser(UUID.randomUUID(), "Ajay", "jwt");

        assertThatThrownBy(() -> service.recordActivity(
                UUID.randomUUID(),
                new ActivityMessageRequest(MessageType.TEXT, UUID.randomUUID(), "spoof", null),
                sender))
                .isInstanceOf(ChatException.class);
        verify(repository, never()).save(any());
    }
}
