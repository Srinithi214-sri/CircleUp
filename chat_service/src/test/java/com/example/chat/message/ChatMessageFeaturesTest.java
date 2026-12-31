package com.example.chat.message;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;

import com.example.chat.attachment.ChatMessageAttachment;
import com.example.chat.attachment.ChatMessageAttachmentRepository;
import com.example.chat.attachment.MediaMetadataClient;
import com.example.chat.cache.ChatCacheService;
import com.example.chat.exception.ChatException;
import com.example.chat.membership.GroupAccessService;
import com.example.chat.security.AuthenticatedUser;

@ExtendWith(MockitoExtension.class)
class ChatMessageFeaturesTest {
    private static final Instant NOW = Instant.parse("2026-12-29T12:00:00Z");

    @Mock private ChatMessageRepository repository;
    @Mock private GroupAccessService groupAccessService;
    @Mock private ChatCacheService cache;
    @Mock private ChatMessageAttachmentRepository attachmentRepository;
    @Mock private MediaMetadataClient mediaMetadataClient;

    private ChatMessageService service;
    private UUID groupId;
    private AuthenticatedUser alice;
    private AuthenticatedUser bob;
    private AuthenticatedUser admin;

    @BeforeEach
    void setUp() {
        service = new ChatMessageService(
                repository, groupAccessService, cache, null, attachmentRepository, mediaMetadataClient,
                Clock.fixed(NOW, ZoneOffset.UTC), 2000, 50, 100);
        groupId = UUID.randomUUID();
        alice = new AuthenticatedUser(UUID.randomUUID(), "Alice", "MEMBER", "tok-a");
        bob = new AuthenticatedUser(UUID.randomUUID(), "Bob", "MEMBER", "tok-b");
        admin = new AuthenticatedUser(UUID.randomUUID(), "Mod", "ADMIN", "tok-mod");
    }

    @Test
    void replyMustBelongToSameGroupAndIncludesPreview() {
        ChatMessage parent = msg(10L, groupId, bob.userId(), "Bob", "Original message");
        when(repository.findById(10L)).thenReturn(Optional.of(parent));
        when(groupAccessService.resolveUsername(groupId, alice.userId(), "Alice", "tok-a")).thenReturn("Alice");
        when(repository.save(any(ChatMessage.class))).thenAnswer(inv -> {
            ChatMessage saved = inv.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", 11L);
            return saved;
        });

        MessageResponse response = service.send(groupId,
                new MessageRequest("Replying!", 10L, "cid-1", null), alice);

        assertThat(response.replyToMessageId()).isEqualTo(10L);
        assertThat(response.replyTo()).isNotNull();
        assertThat(response.replyTo().contentPreview()).isEqualTo("Original message");
        assertThat(response.clientMessageId()).isEqualTo("cid-1");

        // Cross-group reply must fail.
        ChatMessage otherGroup = msg(99L, UUID.randomUUID(), bob.userId(), "Bob", "Secret");
        when(repository.findById(99L)).thenReturn(Optional.of(otherGroup));
        assertThatThrownBy(() -> service.send(groupId, new MessageRequest("steal", 99L, null, null), alice))
                .isInstanceOf(ChatException.class)
                .hasMessageContaining("not found in this group");
    }

    @Test
    void editIsSenderOnlySetsEditedAtAndEvictsCache() {
        ChatMessage original = msg(5L, groupId, alice.userId(), "Alice", "typo");
        when(repository.findById(5L)).thenReturn(Optional.of(original));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        assertThatThrownBy(() -> service.editMessage(groupId, 5L, "hacked", bob))
                .isInstanceOf(AccessDeniedException.class);

        MessageResponse edited = service.editMessage(groupId, 5L, "fixed", alice);
        assertThat(edited.content()).isEqualTo("fixed");
        assertThat(edited.editedAt()).isEqualTo(NOW);
        verify(cache).evictRecentMessages(groupId);
    }

    @Test
    void softDeleteCreatesTombstoneAndBlocksEdit() {
        ChatMessage original = msg(6L, groupId, alice.userId(), "Alice", "sensitive");
        when(repository.findById(6L)).thenReturn(Optional.of(original));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        assertThatThrownBy(() -> service.deleteMessage(groupId, 6L, bob))
                .isInstanceOf(AccessDeniedException.class);

        MessageResponse deleted = service.deleteMessage(groupId, 6L, alice);
        assertThat(deleted.deleted()).isTrue();
        assertThat(deleted.content()).isEqualTo(ChatMessage.TOMBSTONE_TEXT);
        assertThat(deleted.attachments()).isEmpty();
        verify(cache).evictRecentMessages(groupId);

        assertThatThrownBy(() -> service.editMessage(groupId, 6L, "nope", alice))
                .isInstanceOf(ChatException.class)
                .hasMessageContaining("Deleted messages cannot be edited");
    }

    @Test
    void moderatorCanSoftDeleteButNonAdminCannot() {
        assertThatThrownBy(() -> service.softDeleteByModerator(groupId, 6L, bob))
                .isInstanceOf(AccessDeniedException.class);

        ChatMessage original = msg(6L, groupId, alice.userId(), "Alice", "abusive");
        when(repository.findById(6L)).thenReturn(Optional.of(original));
        when(repository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        Optional<MessageResponse> tombstone = service.softDeleteByModerator(groupId, 6L, admin);
        assertThat(tombstone).isPresent();
        assertThat(tombstone.get().deleted()).isTrue();
        assertThat(tombstone.get().content()).isEqualTo(ChatMessage.TOMBSTONE_TEXT);
    }

    @Test
    void attachmentMustBelongToSameGroup() {
        UUID mediaId = UUID.randomUUID();
        when(mediaMetadataClient.fetchMetadata(mediaId, "tok-a")).thenReturn(
                new MediaMetadataClient.MediaMetadata(mediaId, "photo.jpg", "image/jpeg", 1234L,
                        alice.userId(), UUID.randomUUID(), true));

        assertThatThrownBy(() -> service.send(groupId,
                new MessageRequest("", null, null, List.of(mediaId)), alice))
                .isInstanceOf(ChatException.class)
                .hasMessageContaining("does not belong to this group");
        verify(repository, never()).save(any());

        when(mediaMetadataClient.fetchMetadata(mediaId, "tok-a")).thenReturn(
                new MediaMetadataClient.MediaMetadata(mediaId, "photo.jpg", "image/jpeg", 1234L,
                        alice.userId(), groupId, true));
        when(groupAccessService.resolveUsername(groupId, alice.userId(), "Alice", "tok-a")).thenReturn("Alice");
        when(repository.save(any(ChatMessage.class))).thenAnswer(inv -> {
            ChatMessage saved = inv.getArgument(0);
            ReflectionTestUtils.setField(saved, "id", 20L);
            return saved;
        });
        when(attachmentRepository.save(any(ChatMessageAttachment.class)))
                .thenAnswer(inv -> inv.getArgument(0));

        MessageResponse response = service.send(groupId,
                new MessageRequest("", null, null, List.of(mediaId)), alice);
        assertThat(response.messageType()).isEqualTo(MessageType.ATTACHMENT);
        assertThat(response.attachments()).hasSize(1);
        assertThat(response.attachments().getFirst().mediaId()).isEqualTo(mediaId);
    }

    @Test
    void searchChecksMembershipForEveryGroupAndRejectsSingleUnauthorizedGroup() {
        when(groupAccessService.isMember(groupId, bob)).thenReturn(false);

        assertThatThrownBy(() -> service.search("cricket", List.of(groupId), 10, 0, bob))
                .isInstanceOf(AccessDeniedException.class);
        verify(repository, never()).searchInGroups(any(), any(), any(Integer.class), any(Integer.class));
    }

    @Test
    void clientMessageIdReturnsExistingMessageWithoutDuplicating() {
        ChatMessage existing = msg(30L, groupId, alice.userId(), "Alice", "hello");
        when(repository.findByGroupIdAndSenderIdAndClientMessageId(groupId, alice.userId(), "retry-1"))
                .thenReturn(Optional.of(existing));

        MessageResponse response = service.send(groupId,
                new MessageRequest("hello", null, "retry-1", null), alice);
        assertThat(response.id()).isEqualTo(30L);
        verify(repository, never()).save(any());
    }

    private static ChatMessage msg(Long id, UUID groupId, UUID senderId, String name, String content) {
        ChatMessage m = new ChatMessage(groupId, senderId, name, content, NOW);
        ReflectionTestUtils.setField(m, "id", id);
        return m;
    }
}
