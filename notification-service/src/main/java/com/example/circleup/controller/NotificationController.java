package com.example.circleup.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.example.circleup.config.CurrentUser;
import com.example.circleup.dto.NotificationResponse;
import com.example.circleup.service.NotificationService;

//For the frontend, through the gateway
@RestController
public class NotificationController {

    private final NotificationService notificationService;

    public NotificationController(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    //The logged-in user's newest notifications
    @GetMapping("/notifications")
    public List<NotificationResponse> getNotifications() {
        return notificationService.getNotifications(CurrentUser.id()).stream()
                .map(NotificationResponse::from)
                .toList();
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
