package com.example.circleup.service;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.example.circleup.dto.NotificationResponse;
import com.example.circleup.exception.NotificationNotFoundException;
import com.example.circleup.model.Notification;
import com.example.circleup.push.WebPushService;
import com.example.circleup.realtime.delivery.RealtimeEventPublisher;
import com.example.circleup.repository.NotificationPreferencesRepository;
import com.example.circleup.repository.NotificationRepository;

@Service
public class NotificationService {

    //What the recipient's browser receives on /user/queue/updates when a notification is saved
    public static final String LIVE_UPDATE_TYPE = "NOTIFICATION_CREATED";

    private final NotificationRepository notificationRepository;
    private final NotificationPreferencesRepository preferencesRepository;
    private final GroupClient groupClient;
    private final RealtimeEventPublisher realtimeEvents;
    private final WebPushService webPush;

    public NotificationService(NotificationRepository notificationRepository,
            NotificationPreferencesRepository preferencesRepository, GroupClient groupClient,
            RealtimeEventPublisher realtimeEvents, WebPushService webPush) {
        this.notificationRepository = notificationRepository;
        this.preferencesRepository = preferencesRepository;
        this.groupClient = groupClient;
        this.realtimeEvents = realtimeEvents;
        this.webPush = webPush;
    }

    //Saves a notification for every member of the group except the sender, and anyone who turned this type
    //off (see NotificationPreferences). Returns how many were saved.
    //Not @Transactional: a database connection should not be held while waiting for group-service.
    //saveAll() has its own transaction, so either all of them are saved or none.
    public int notifyGroup(UUID groupId, UUID senderId, String type, String message, UUID referenceId) {
        return notifyMembers(groupId, senderId, type, message, referenceId, memberId -> true);
    }

    //Same as notifyGroup, but only the members that pass the filter are notified (e.g. an expense's participants)
    public int notifyMembers(UUID groupId, UUID senderId, String type, String message, UUID referenceId,
            Predicate<UUID> recipients) {
        return notifyEach(groupId, senderId, type, referenceId,
                memberId -> recipients.test(memberId) ? message : null);
    }

    //Each member gets the message messageFor gives them; a member it gives null is not notified.
    //For notifications worded for the reader, e.g. "Asha paid you" and "Your payment to Ravi".
    public int notifyEach(UUID groupId, UUID senderId, String type, UUID referenceId,
            Function<UUID, String> messageFor) {
        Set<UUID> members = groupClient.getMembers(groupId);
        if (!members.contains(senderId)) {
            throw new AccessDeniedException("Only members can notify the group");
        }

        return notifyUsers(members, groupId, senderId, type, referenceId, messageFor);
    }

    //Same as notifyEach, but does not ask group-service who is in the group: the caller already knows
    public int notifyUsers(Set<UUID> users, UUID groupId, UUID senderId, String type, UUID referenceId,
            Function<UUID, String> messageFor) {
        if (users.isEmpty()) {
            return 0;
        }
        Set<UUID> turnedOff = preferencesRepository.findUsersWithTypeDisabled(type, users);

        Instant now = Instant.now();
        List<Notification> notifications = users.stream()
                .filter(userId -> !userId.equals(senderId))
                .filter(userId -> !turnedOff.contains(userId))
                .filter(userId -> messageFor.apply(userId) != null)
                .map(userId -> {
                    Notification notification = new Notification();
                    notification.setRecipientId(userId);
                    notification.setSenderId(senderId);
                    notification.setGroupId(groupId);
                    notification.setType(type);
                    notification.setMessage(messageFor.apply(userId));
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
        webPush.sendLater(saved);
        return saved.size();
    }

    //The user's 50 newest non-CHAT notifications, newest first.
    //Existing CHAT rows remain stored in notify_db (not deleted) but are excluded from the general bell.
    public List<Notification> getNotifications(UUID userId) {
        return notificationRepository.findTop50ByRecipientIdAndTypeNotOrderByCreatedAtDesc(userId, "CHAT");
    }

    //Another user's notification gives the same error as one that does not exist
    @Transactional
    public Notification markAsRead(UUID id, UUID userId) {
        Notification notification = notificationRepository.findByIdAndRecipientId(id, userId)
                .orElseThrow(() -> new NotificationNotFoundException(id));
        notification.setRead(true);
        return notification;
    }

    @Transactional
    public void markAllAsRead(UUID userId) {
        notificationRepository.markAllAsRead(userId, "CHAT");
    }

    //The group was deleted in group-service, so its notifications (and mutes) point at nothing any more
    @Transactional
    public int deleteForGroup(UUID groupId) {
        preferencesRepository.deleteMutesOfGroup(groupId);
        return notificationRepository.deleteByGroupId(groupId);
    }
}
