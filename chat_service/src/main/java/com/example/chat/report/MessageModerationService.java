package com.example.chat.report;

import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.chat.exception.ChatException;
import com.example.chat.membership.GroupAccessService;
import com.example.chat.message.ChatMessage;
import com.example.chat.message.ChatMessageRepository;
import com.example.chat.security.AuthenticatedUser;

@Service
public class MessageModerationService {
    private static final int MAX_LIST_LIMIT = 100;

    private final MessageReportRepository reportRepository;
    private final ChatMessageRepository messageRepository;
    private final GroupAccessService groupAccessService;
    private final Clock clock;

    public MessageModerationService(MessageReportRepository reportRepository,
                                    ChatMessageRepository messageRepository,
                                    GroupAccessService groupAccessService,
                                    Clock clock) {
        this.reportRepository = reportRepository;
        this.messageRepository = messageRepository;
        this.groupAccessService = groupAccessService;
        this.clock = clock;
    }

    @Transactional
    public MessageReportResponse submitReport(UUID groupId, Long messageId,
                                              ReportMessageRequest request, AuthenticatedUser reporter) {
        groupAccessService.requireMember(groupId, reporter);

        ChatMessage message = messageRepository.findById(messageId)
                .filter(m -> groupId.equals(m.getGroupId()))
                .orElseThrow(() -> new ChatException(HttpStatus.NOT_FOUND, "MESSAGE_NOT_FOUND",
                        "Message was not found in this group"));

        if (reporter.userId().equals(message.getSenderId())) {
            throw new ChatException(HttpStatus.BAD_REQUEST, "SELF_REPORT",
                    "You cannot report your own message");
        }
        if (reportRepository.existsByMessageIdAndReporterId(messageId, reporter.userId())) {
            throw new ChatException(HttpStatus.CONFLICT, "DUPLICATE_REPORT",
                    "You have already reported this message");
        }

        MessageReport saved = reportRepository.save(new MessageReport(
                messageId, groupId, reporter.userId(), request.reason(), request.details(), clock.instant()));
        return MessageReportResponse.from(saved, message.getContent(), message.getSenderId(),
                message.getSenderUsername());
    }

    @Transactional(readOnly = true)
    public List<MessageReportResponse> myReportsInGroup(UUID groupId, AuthenticatedUser user) {
        groupAccessService.requireMember(groupId, user);
        return hydrate(reportRepository.findByGroupIdAndReporterIdOrderByCreatedAtDesc(groupId, user.userId()));
    }

    @Transactional(readOnly = true)
    public List<MessageReportResponse> listReports(ReportStatus status, Integer limitParam, AuthenticatedUser moderator) {
        requireModerator(moderator);
        int limit = limitParam == null ? 50 : Math.min(Math.max(limitParam, 1), MAX_LIST_LIMIT);
        List<MessageReport> reports = status == null
                ? reportRepository.findAllByOrderByCreatedAtDesc(PageRequest.of(0, limit))
                : reportRepository.findByStatusOrderByCreatedAtAsc(status, PageRequest.of(0, limit));
        return hydrate(reports);
    }

    @Transactional
    public ReviewOutcome reviewReport(Long reportId, ReviewReportRequest request, AuthenticatedUser moderator) {
        requireModerator(moderator);
        MessageReport report = reportRepository.findById(reportId)
                .orElseThrow(() -> new ChatException(HttpStatus.NOT_FOUND, "REPORT_NOT_FOUND",
                        "Report was not found"));
        if (!report.getStatus().canTransitionTo(request.status())) {
            throw new ChatException(HttpStatus.CONFLICT, "INVALID_REPORT_TRANSITION",
                    "Cannot transition report from " + report.getStatus() + " to " + request.status());
        }
        boolean shouldDelete = request.status() == ReportStatus.ACTIONED
                && Boolean.TRUE.equals(request.deleteMessage());
        report.review(request.status(), moderator.userId(), request.resolutionNote(), shouldDelete, clock.instant());
        MessageReport saved = reportRepository.save(report);
        ChatMessage message = messageRepository.findById(saved.getMessageId()).orElse(null);
        MessageReportResponse response = message == null
                ? MessageReportResponse.from(saved)
                : MessageReportResponse.from(saved, message.getContent(), message.getSenderId(),
                        message.getSenderUsername());
        return new ReviewOutcome(response, shouldDelete);
    }

    public record ReviewOutcome(MessageReportResponse report, boolean deleteMessage) {
    }

    private void requireModerator(AuthenticatedUser user) {
        if (user == null || !user.isAdmin()) {
            throw new AccessDeniedException("Moderator privileges are required");
        }
    }

    private List<MessageReportResponse> hydrate(List<MessageReport> reports) {
        if (reports.isEmpty()) {
            return List.of();
        }
        List<Long> messageIds = reports.stream().map(MessageReport::getMessageId).distinct().toList();
        Map<Long, ChatMessage> messagesById = new HashMap<>();
        for (ChatMessage msg : messageRepository.findAllById(messageIds)) {
            messagesById.put(msg.getId(), msg);
        }
        return reports.stream().map(report -> {
            ChatMessage msg = messagesById.get(report.getMessageId());
            if (msg == null) {
                return MessageReportResponse.from(report);
            }
            return MessageReportResponse.from(report, msg.getContent(), msg.getSenderId(), msg.getSenderUsername());
        }).toList();
    }
}
