package com.example.circleup.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.example.circleup.config.CurrentUser;
import com.example.circleup.dto.NotificationResponse;
import com.example.circleup.dto.UnreadCountResponse;
import com.example.circleup.service.NotificationService;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

//For the frontend, through the gateway
@RestController
public class NotificationController {

    private final NotificationService notificationService;

    public NotificationController(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    //The logged-in user's newest notifications. For the ones after that, send the id of the last one you have:
    //GET /notifications?before=<id>&limit=20
    @GetMapping("/notifications")
    public List<NotificationResponse> getNotifications(@RequestParam(required = false) UUID before,
                                                       @RequestParam(defaultValue = "50") @Min(1) @Max(50) int limit) {
        return notificationService.getNotifications(CurrentUser.id(), before, limit).stream()
                .map(NotificationResponse::from)
                .toList();
    }

    //The real number of unread ones, also when there are more than fit in the list
    @GetMapping("/notifications/unread-count")
    public UnreadCountResponse countUnread() {
        return new UnreadCountResponse(notificationService.countUnread(CurrentUser.id()));
    }

    //Opening a circle marks everything about it as read, in one request
    @PatchMapping("/notifications/groups/{groupId}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void markGroupAsRead(@PathVariable UUID groupId) {
        notificationService.markGroupAsRead(CurrentUser.id(), groupId);
    }

    @PatchMapping("/notifications/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void markAllAsRead() {
        notificationService.markAllAsRead(CurrentUser.id());
    }

    @PatchMapping("/notifications/{id}/read")
    public NotificationResponse markAsRead(@PathVariable UUID id) {
        return NotificationResponse.from(notificationService.markAsRead(id, CurrentUser.id()));
    }
}
