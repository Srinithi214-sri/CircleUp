package com.example.circleup.service;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import org.springframework.data.domain.Limit;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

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
        onceSaved(() -> {
            for (Notification notification : saved) {
                realtimeEvents.publishToUser(notification.getRecipientId(), LIVE_UPDATE_TYPE,
                        NotificationResponse.from(notification));
            }
            webPush.sendLater(saved);
        });
        return saved.size();
    }

    //A chat message: only a pop-up for people who are not looking at the chat, nothing in the bell.
    //(The unread messages are counted by chat-service, on the circle itself.)
    //Only for members of the group, whoever the caller says it is for. Returns how many people that is.
    public int popUpChatMessage(UUID groupId, UUID senderId, String senderName, String preview, Set<UUID> recipients) {
        if (recipients.isEmpty() || !webPush.isOn()) {
            return 0;
        }
        Set<UUID> members = groupClient.getMembers(groupId);
        if (!members.contains(senderId)) {
            throw new AccessDeniedException("Only members can notify the group");
        }
        Set<UUID> targets = recipients.stream()
                .filter(userId -> members.contains(userId) && !userId.equals(senderId))
                .collect(Collectors.toSet());
        webPush.sendChatMessageLater(groupId, senderName, preview, targets);
        return targets.size();
    }

    //Runs it straight away, or, inside a transaction, once that is committed. When it is rolled back,
    //nothing was saved, so nobody should be told anything.
    static void onceSaved(Runnable action) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            action.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                action.run();
            }
        });
    }

    //The user's newest non-CHAT notifications, newest first; with "before", the ones older than that one.
    //Existing CHAT rows are excluded from the general bell.
    @Transactional(readOnly = true)
    public List<Notification> getNotifications(UUID userId, UUID before, int limit) {
        if (before == null) {
            return notificationRepository.findByRecipientIdAndTypeNotOrderByCreatedAtDescIdDesc(
                    userId, "CHAT", Limit.of(limit));
        }
        Notification last = notificationRepository.findByIdAndRecipientId(before, userId)
                .orElseThrow(() -> new NotificationNotFoundException(before));
        return notificationRepository.findOlderThan(userId, "CHAT", last.getCreatedAt(), last.getId(), Limit.of(limit));
    }

    public long countUnread(UUID userId) {
        return notificationRepository.countUnread(userId, "CHAT");
    }

    @Transactional
    public void markGroupAsRead(UUID userId, UUID groupId) {
        notificationRepository.markGroupAsRead(userId, groupId, "CHAT");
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
