package com.example.circleup.service;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.circleup.dto.NotificationResponse;
import com.example.circleup.exception.NotificationNotFoundException;
import com.example.circleup.model.Notification;
import com.example.circleup.realtime.delivery.RealtimeEventPublisher;
import com.example.circleup.repository.NotificationRepository;

@Service
public class NotificationService {

    //What the recipient's browser receives on /user/queue/updates when a notification is saved
    public static final String LIVE_UPDATE_TYPE = "NOTIFICATION_CREATED";

    private final NotificationRepository notificationRepository;
    private final GroupClient groupClient;
    private final RealtimeEventPublisher realtimeEvents;

    public NotificationService(NotificationRepository notificationRepository, GroupClient groupClient,
            RealtimeEventPublisher realtimeEvents) {
        this.notificationRepository = notificationRepository;
        this.groupClient = groupClient;
        this.realtimeEvents = realtimeEvents;
    }

    //Saves a notification for every member of the group except the sender. Returns how many were saved.
    //Not @Transactional: a database connection should not be held while waiting for group-service.
    //saveAll() has its own transaction, so either all of them are saved or none.
    public int notifyGroup(UUID groupId, UUID senderId, String type, String message, UUID referenceId) {
        return notifyMembers(groupId, senderId, type, message, referenceId, memberId -> true);
    }

    //Same as notifyGroup, but only the members that pass the filter are notified (e.g. an expense's participants)
    public int notifyMembers(UUID groupId, UUID senderId, String type, String message, UUID referenceId,
            Predicate<UUID> recipients) {
        Set<UUID> members = groupClient.getMembers(groupId);
        if (!members.contains(senderId)) {
            throw new AccessDeniedException("Only members can notify the group");
        }

        Instant now = Instant.now();
        List<Notification> notifications = members.stream()
                .filter(memberId -> !memberId.equals(senderId))
                .filter(recipients)
                .map(memberId -> {
                    Notification notification = new Notification();
                    notification.setRecipientId(memberId);
                    notification.setSenderId(senderId);
                    notification.setGroupId(groupId);
                    notification.setType(type);
                    notification.setMessage(message);
                    notification.setReferenceId(referenceId);
                    notification.setCreatedAt(now);
                    return notification;
                })
                .toList();
        List<Notification> saved = notificationRepository.saveAll(notifications);

        //Only after saving: a browser told "new notification" may fetch the list straight away.
        //The same shape as GET /notifications returns, so the frontend can add it to the list as it is.
        for (Notification notification : saved) {
            realtimeEvents.publishToUser(notification.getRecipientId(), LIVE_UPDATE_TYPE,
                    NotificationResponse.from(notification));
        }
        return saved.size();
    }

    //The user's 50 newest notifications, newest first
    public List<Notification> getNotifications(UUID userId) {
        return notificationRepository.findTop50ByRecipientIdOrderByCreatedAtDesc(userId);
    }

    //Another user's notification gives the same error as one that does not exist
    @Transactional
    public Notification markAsRead(UUID id, UUID userId) {
        Notification notification = notificationRepository.findByIdAndRecipientId(id, userId)
                .orElseThrow(() -> new NotificationNotFoundException(id));
        notification.setRead(true);
        return notification;
    }

    //The group was deleted in group-service, so its notifications point at nothing any more
    @Transactional
    public int deleteForGroup(UUID groupId) {
        return notificationRepository.deleteByGroupId(groupId);
    }
}
