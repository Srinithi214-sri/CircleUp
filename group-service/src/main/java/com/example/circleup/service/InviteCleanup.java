package com.example.circleup.service;

import java.time.Duration;
import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.example.circleup.repository.GroupInviteRepository;

//Every night: deletes invites that stopped working a while ago. They hold email addresses and phone numbers,
//which should not be kept forever.
@Component
public class InviteCleanup {

    private static final Logger log = LoggerFactory.getLogger(InviteCleanup.class);

    private final GroupInviteRepository inviteRepository;
    private final InviteEmailLimit emailLimit;
    private final Duration keepFor;

    public InviteCleanup(GroupInviteRepository inviteRepository, InviteEmailLimit emailLimit,
                         @Value("${circleup.invites.keep-old-for}") Duration keepFor) {
        this.inviteRepository = inviteRepository;
        this.emailLimit = emailLimit;
        this.keepFor = keepFor;
    }

    @Scheduled(cron = "0 30 3 * * *")
    @Transactional
    public void deleteOld() {
        int deleted = inviteRepository.deleteOldInvites(Instant.now().minus(keepFor));
        emailLimit.forgetOld();
        log.info("Deleted {} old invites", deleted);
    }
}
