package com.example.circleup.service;

import java.time.Duration;
import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.example.circleup.repository.HandledEvents;
import com.example.circleup.repository.NotificationRepository;

//Every night: deletes old notifications, so the table does not grow forever
@Component
public class NotificationCleanup {

    //Longer than any event waits on the stream, so a late repeat is still recognised
    private static final Duration KEEP_HANDLED_EVENTS_FOR = Duration.ofDays(30);

    private static final Logger log = LoggerFactory.getLogger(NotificationCleanup.class);

    private final NotificationRepository notificationRepository;
    private final HandledEvents handledEvents;
    private final Duration keepFor;

    public NotificationCleanup(NotificationRepository notificationRepository, HandledEvents handledEvents,
            @Value("${circleup.notifications.keep-for}") Duration keepFor) {
        this.notificationRepository = notificationRepository;
        this.handledEvents = handledEvents;
        this.keepFor = keepFor;
    }

    @Scheduled(cron = "0 0 3 * * *")
    @Transactional
    public void deleteOld() {
        int deleted = notificationRepository.deleteCreatedBefore(Instant.now().minus(keepFor));
        handledEvents.deleteBefore(Instant.now().minus(KEEP_HANDLED_EVENTS_FOR));
        log.info("Deleted {} notifications older than {} days", deleted, keepFor.toDays());
    }
}
