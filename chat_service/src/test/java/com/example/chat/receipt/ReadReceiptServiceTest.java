package com.example.chat.receipt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;

import com.example.chat.exception.ChatException;
import com.example.chat.membership.GroupAccessService;
import com.example.chat.message.ChatMessage;
import com.example.chat.message.ChatMessageRepository;
import com.example.chat.security.AuthenticatedUser;

@ExtendWith(MockitoExtension.class)
class ReadReceiptServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-29T10:00:00Z");

    @Mock private ChatGroupReadStateRepository readStateRepository;
    @Mock private ChatMessageRepository messageRepository;
    @Mock private GroupAccessService groupAccessService;
    @Mock private SimpMessagingTemplate messagingTemplate;

    private ReadReceiptService service;
    private UUID groupId;
    private AuthenticatedUser user;

    @BeforeEach
    void setUp() {
        service = new ReadReceiptService(
                readStateRepository, messageRepository, groupAccessService, messagingTemplate,
                Clock.fixed(NOW, ZoneOffset.UTC));
        groupId = UUID.randomUUID();
        user = new AuthenticatedUser(UUID.randomUUID(), "Alice", "MEMBER", "tok");
    }

    @Test
    void markReadBroadcastsOnlyWhenTheWatermarkMoves() {
        ChatMessage m10 = msg(10L, groupId);
        ChatMessage m5 = msg(5L, groupId);
        when(messageRepository.findById(10L)).thenReturn(Optional.of(m10));
        when(messageRepository.findById(5L)).thenReturn(Optional.of(m5));
        ChatGroupReadState state = new ChatGroupReadState(groupId, user.userId());
        state.advanceRead(10L, NOW);
        when(readStateRepository.findById(new ChatGroupReadStateId(groupId, user.userId())))
                .thenReturn(Optional.of(state));
        when(readStateRepository.advance(groupId, user.userId(), 10L, 10L, NOW)).thenReturn(1);
        when(readStateRepository.advance(groupId, user.userId(), 5L, 5L, NOW)).thenReturn(0);

        ReadStateResponse first = service.markRead(groupId, 10L, user);
        assertThat(first.lastReadMessageId()).isEqualTo(10L);
        assertThat(first.lastDeliveredMessageId()).isEqualTo(10L);
        verify(messagingTemplate).convertAndSend(eq("/topic/groups/" + groupId),
                any(ReadReceiptService.ReceiptBroadcastEvent.class));

        // Regressing watermark should be a no-op and not broadcast again.
        ReadStateResponse regressed = service.markRead(groupId, 5L, user);
        assertThat(regressed.lastReadMessageId()).isEqualTo(10L);
        assertThat(regressed.lastDeliveredMessageId()).isEqualTo(10L);
        verify(messagingTemplate, times(1)).convertAndSend(eq("/topic/groups/" + groupId),
                any(ReadReceiptService.ReceiptBroadcastEvent.class));
    }

    @Test
    void rejectsNonMemberAndCrossGroupMessage() {
        doThrow(new AccessDeniedException("denied")).when(groupAccessService).requireMember(groupId, user);
        assertThatThrownBy(() -> service.markRead(groupId, 1L, user))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.getGroupReceipts(groupId, user))
                .isInstanceOf(AccessDeniedException.class);
        verify(messagingTemplate, never()).convertAndSend(any(String.class), any(Object.class));
    }

    @Test
    void rejectsMessageBelongingToAnotherGroup() {
        when(messageRepository.findById(99L)).thenReturn(Optional.of(msg(99L, UUID.randomUUID())));
        assertThatThrownBy(() -> service.markDelivered(groupId, 99L, user))
                .isInstanceOf(ChatException.class)
                .hasMessageContaining("not found");
    }

    private static ChatMessage msg(Long id, UUID groupId) {
        ChatMessage m = new ChatMessage(groupId, UUID.randomUUID(), "Bob", "hi", NOW);
        ReflectionTestUtils.setField(m, "id", id);
        return m;
    }
}
