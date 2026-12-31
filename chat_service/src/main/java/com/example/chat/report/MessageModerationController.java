package com.example.chat.report;

import java.util.List;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.example.chat.message.ChatMessageEvent;
import com.example.chat.message.ChatMessageService;
import com.example.chat.security.AuthenticatedUser;
import com.example.chat.security.CurrentUserProvider;

import jakarta.validation.Valid;

@RestController
public class MessageModerationController {
    private final MessageModerationService moderationService;
    private final ChatMessageService messageService;
    private final SimpMessagingTemplate messagingTemplate;
    private final CurrentUserProvider currentUserProvider;

    @Autowired
    public MessageModerationController(MessageModerationService moderationService,
                                       @Autowired(required = false) ChatMessageService messageService,
                                       @Autowired(required = false) SimpMessagingTemplate messagingTemplate,
                                       CurrentUserProvider currentUserProvider) {
        this.moderationService = moderationService;
        this.messageService = messageService;
        this.messagingTemplate = messagingTemplate;
        this.currentUserProvider = currentUserProvider;
    }

    @PostMapping("/groups/{groupId}/messages/{messageId}/reports")
    public ResponseEntity<MessageReportResponse> submit(@PathVariable UUID groupId,
                                                        @PathVariable Long messageId,
                                                        @Valid @RequestBody ReportMessageRequest request) {
        MessageReportResponse response = moderationService.submitReport(
                groupId, messageId, request, currentUserProvider.currentUser());
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping("/groups/{groupId}/reports/mine")
    public List<MessageReportResponse> myReports(@PathVariable UUID groupId) {
        return moderationService.myReportsInGroup(groupId, currentUserProvider.currentUser());
    }

    @GetMapping("/moderation/reports")
    public List<MessageReportResponse> listQueue(@RequestParam(required = false) ReportStatus status,
                                                 @RequestParam(required = false) Integer limit) {
        return moderationService.listReports(status, limit, currentUserProvider.currentUser());
    }

    @PatchMapping("/moderation/reports/{reportId}")
    public MessageReportResponse review(@PathVariable Long reportId,
                                        @Valid @RequestBody ReviewReportRequest request) {
        AuthenticatedUser moderator = currentUserProvider.currentUser();
        MessageModerationService.ReviewOutcome outcome = moderationService.reviewReport(reportId, request, moderator);
        if (outcome.deleteMessage() && messageService != null) {
            messageService.softDeleteByModerator(
                    outcome.report().groupId(), outcome.report().messageId(), moderator)
                    .ifPresent(tombstone -> {
                        if (messagingTemplate != null) {
                            messagingTemplate.convertAndSend(
                                    "/topic/groups/" + tombstone.groupId(),
                                    ChatMessageEvent.deleted(tombstone));
                        }
                    });
        }
        return outcome.report();
    }
}
