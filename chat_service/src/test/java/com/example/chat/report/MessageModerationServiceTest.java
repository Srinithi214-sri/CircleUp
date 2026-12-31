package com.example.chat.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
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

import com.example.chat.exception.ChatException;
import com.example.chat.membership.GroupAccessService;
import com.example.chat.message.ChatMessage;
import com.example.chat.message.ChatMessageRepository;
import com.example.chat.security.AuthenticatedUser;

@ExtendWith(MockitoExtension.class)
class MessageModerationServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-29T10:00:00Z");

    @Mock private MessageReportRepository reportRepository;
    @Mock private ChatMessageRepository messageRepository;
    @Mock private GroupAccessService groupAccessService;

    private MessageModerationService service;
    private UUID groupId;
    private AuthenticatedUser member;
    private AuthenticatedUser sender;
    private AuthenticatedUser admin;

    @BeforeEach
    void setUp() {
        service = new MessageModerationService(
                reportRepository, messageRepository, groupAccessService, Clock.fixed(NOW, ZoneOffset.UTC));
        groupId = UUID.randomUUID();
        member = new AuthenticatedUser(UUID.randomUUID(), "Bob", "MEMBER", "tok-bob");
        sender = new AuthenticatedUser(UUID.randomUUID(), "Alice", "MEMBER", "tok-alice");
        admin = new AuthenticatedUser(UUID.randomUUID(), "Mod", "ADMIN", "tok-mod");
    }

    @Test
    void memberCanReportMessageInSameGroup() {
        ChatMessage message = message(42L, groupId, sender.userId(), "Alice", "Abusive text");
        when(messageRepository.findById(42L)).thenReturn(Optional.of(message));
        when(reportRepository.existsByMessageIdAndReporterId(42L, member.userId())).thenReturn(false);
        when(reportRepository.save(any(MessageReport.class))).thenAnswer(inv -> {
            MessageReport r = inv.getArgument(0);
            ReflectionTestUtils.setField(r, "id", 7L);
            return r;
        });

        MessageReportResponse response = service.submitReport(
                groupId, 42L, new ReportMessageRequest(ReportReason.HARASSMENT, "Mean comment"), member);

        assertThat(response.id()).isEqualTo(7L);
        assertThat(response.status()).isEqualTo(ReportStatus.OPEN);
        assertThat(response.reporterId()).isEqualTo(member.userId());
        assertThat(response.messagePreview()).isEqualTo("Abusive text");
    }

    @Test
    void nonMemberCannotSubmitReport() {
        doThrow(new AccessDeniedException("Not a member"))
                .when(groupAccessService).requireMember(groupId, member);

        assertThatThrownBy(() -> service.submitReport(
                groupId, 42L, new ReportMessageRequest(ReportReason.SPAM, null), member))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void cannotReportMessageFromDifferentGroup() {
        ChatMessage otherGroupMsg = message(42L, UUID.randomUUID(), sender.userId(), "Alice", "Secret");
        when(messageRepository.findById(42L)).thenReturn(Optional.of(otherGroupMsg));

        assertThatThrownBy(() -> service.submitReport(
                groupId, 42L, new ReportMessageRequest(ReportReason.SPAM, null), member))
                .isInstanceOf(ChatException.class)
                .hasMessageContaining("not found");
    }

    @Test
    void cannotReportOwnMessageOrDuplicateReport() {
        ChatMessage own = message(42L, groupId, sender.userId(), "Alice", "Oops");
        when(messageRepository.findById(42L)).thenReturn(Optional.of(own));

        assertThatThrownBy(() -> service.submitReport(
                groupId, 42L, new ReportMessageRequest(ReportReason.OTHER, null), sender))
                .isInstanceOf(ChatException.class)
                .hasMessageContaining("own message");

        when(reportRepository.existsByMessageIdAndReporterId(42L, member.userId())).thenReturn(true);
        assertThatThrownBy(() -> service.submitReport(
                groupId, 42L, new ReportMessageRequest(ReportReason.SPAM, null), member))
                .isInstanceOf(ChatException.class)
                .hasMessageContaining("already reported");
    }

    @Test
    void nonAdminCannotViewOrReviewModerationQueue() {
        assertThatThrownBy(() -> service.listReports(ReportStatus.OPEN, 10, member))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> service.reviewReport(
                1L, new ReviewReportRequest(ReportStatus.DISMISSED, "nope", false), member))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void adminCanReviewAndActionReportAndBlocksInvalidTransitions() {
        MessageReport report = new MessageReport(42L, groupId, member.userId(), ReportReason.HATE_SPEECH, "bad", NOW);
        ReflectionTestUtils.setField(report, "id", 1L);
        when(reportRepository.findById(1L)).thenReturn(Optional.of(report));
        when(reportRepository.save(any(MessageReport.class))).thenAnswer(inv -> inv.getArgument(0));
        when(messageRepository.findById(42L))
                .thenReturn(Optional.of(message(42L, groupId, sender.userId(), "Alice", "bad")));

        MessageModerationService.ReviewOutcome outcome = service.reviewReport(
                1L, new ReviewReportRequest(ReportStatus.ACTIONED, "Removed", true), admin);

        assertThat(outcome.deleteMessage()).isTrue();
        assertThat(outcome.report().status()).isEqualTo(ReportStatus.ACTIONED);
        assertThat(outcome.report().reviewedBy()).isEqualTo(admin.userId());
        assertThat(outcome.report().actionDeletedMessage()).isTrue();

        assertThatThrownBy(() -> service.reviewReport(
                1L, new ReviewReportRequest(ReportStatus.DISMISSED, "reopen", false), admin))
                .isInstanceOf(ChatException.class)
                .hasMessageContaining("Cannot transition");
    }

    @Test
    void adminCanListOpenReports() {
        MessageReport report = new MessageReport(42L, groupId, member.userId(), ReportReason.SPAM, null, NOW);
        when(reportRepository.findByStatusOrderByCreatedAtAsc(any(), any())).thenReturn(List.of(report));
        when(messageRepository.findAllById(List.of(42L)))
                .thenReturn(List.of(message(42L, groupId, sender.userId(), "Alice", "buy crypto")));

        List<MessageReportResponse> queue = service.listReports(ReportStatus.OPEN, 20, admin);
        assertThat(queue).hasSize(1);
        assertThat(queue.getFirst().messagePreview()).isEqualTo("buy crypto");
    }

    private static ChatMessage message(Long id, UUID groupId, UUID senderId, String name, String content) {
        ChatMessage m = new ChatMessage(groupId, senderId, name, content, NOW);
        ReflectionTestUtils.setField(m, "id", id);
        return m;
    }
}
