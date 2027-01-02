package com.example.circleup.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.mail.MailException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import com.example.circleup.dto.CreateInviteRequest;
import com.example.circleup.dto.InviteResponse;
import com.example.circleup.events.GroupChange;
import com.example.circleup.events.MemberAddedEvent;
import com.example.circleup.exception.GroupFullException;
import com.example.circleup.exception.InviteLinkException;
import com.example.circleup.exception.InviteNotSentException;
import com.example.circleup.model.GroupInvite;
import com.example.circleup.model.GroupMember;
import com.example.circleup.model.GroupRole;
import com.example.circleup.model.Groups;
import com.example.circleup.model.InviteChannel;
import com.example.circleup.repository.GroupInviteRepository;
import com.example.circleup.repository.GroupRepository;

import jakarta.mail.MessagingException;

//Personal invites: a single-use link for one email address or phone number, valid for 7 days.
//Only the owner and admins can invite, see the open invites and cancel them.
//  email  group-service emails the link; only the account with that email address can use it
//  phone  the link is given to the inviter to send from WhatsApp or Messages; whoever opens it first joins
@Service
public class InviteService {

    static final Duration LIFETIME = Duration.ofDays(7);

    //A country code and 8 to 15 digits in all, e.g. +919876543210
    private static final Pattern PHONE = Pattern.compile("\\+[1-9]\\d{7,14}");
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{20,100}");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final GroupService groupService;
    private final GroupRepository groupRepository;
    private final GroupInviteRepository inviteRepository;
    private final InviteMailer mailer;
    private final InviteEmailLimit emailLimit;
    private final TransactionTemplate transaction;
    private final ApplicationEventPublisher events;
    private final String frontendUrl;
    private final int maxMembers;

    public InviteService(GroupService groupService,
                         GroupRepository groupRepository,
                         GroupInviteRepository inviteRepository,
                         InviteMailer mailer,
                         InviteEmailLimit emailLimit,
                         PlatformTransactionManager transactionManager,
                         ApplicationEventPublisher events,
                         @Value("${circleup.invites.frontend-url}") String frontendUrl,
                         @Value("${circleup.groups.max-members}") int maxMembers) {
        this.groupService = groupService;
        this.groupRepository = groupRepository;
        this.inviteRepository = inviteRepository;
        this.mailer = mailer;
        this.emailLimit = emailLimit;
        this.transaction = new TransactionTemplate(transactionManager);
        this.events = events;
        this.frontendUrl = frontendUrl.replaceAll("/+$", "");
        this.maxMembers = maxMembers;
    }

    //Creates an invite and, for an email, sends it. Inviting the same person again replaces their unused invite.
    //Not @Transactional: the invite is saved first (its own transaction), then the email is sent with no
    //database connection held while Gmail answers. If sending fails, the invite is deleted again; an older
    //invite is only replaced once the new one has been sent, so its link keeps working until then.
    public InviteResponse invite(UUID groupId, UUID requesterId, String requesterName, CreateInviteRequest request) {
        boolean byEmail = hasText(request.getEmail());
        boolean byPhone = hasText(request.getPhone());
        if (byEmail == byPhone) {
            throw badRequest("Give an email address or a phone number, not both.");
        }
        InviteChannel channel = byEmail ? InviteChannel.EMAIL : InviteChannel.PHONE;
        String recipient = byEmail ? request.getEmail().strip().toLowerCase(Locale.ROOT) : normalizePhone(request.getPhone());
        if (byEmail && !mailer.isConfigured()) {
            throw InviteNotSentException.emailNotSetUp();
        }

        String token = newToken();
        String link = frontendUrl + "/invite/" + token;
        String inviterName = hasText(requesterName) ? requesterName.strip() : "Someone";
        Instant now = Instant.now();

        Saved saved = transaction.execute(status -> {
            Groups group = groupService.findGroupForChange(groupId, requesterId, GroupRole.ADMIN, "invite people");
            if (inviteRepository.countOpenInvitesOfOthers(groupId, channel, recipient) >= maxMembers) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "This circle already has " + maxMembers
                        + " open invites. Cancel some before sending more.");
            }
            if (byEmail) {
                emailLimit.countOne(requesterId, recipient);
            }
            GroupInvite invite = inviteRepository.saveAndFlush(new GroupInvite(group, channel, recipient, hash(token),
                    requesterId, inviterName, now, now.plus(LIFETIME)));
            if (byPhone) {
                deleteOlderInvites(groupId, invite);
            }
            return new Saved(invite, group.getGroupName());
        });

        if (channel == InviteChannel.PHONE) {
            return InviteResponse.from(saved.invite(), now, link);
        }
        try {
            mailer.sendInvite(recipient, inviterName, saved.groupName(), link);
        } catch (MailException | MessagingException e) {
            transaction.executeWithoutResult(status -> inviteRepository.deleteById(saved.invite().getInviteId()));
            throw InviteNotSentException.emailFailed(recipient);
        }
        transaction.executeWithoutResult(status -> deleteOlderInvites(groupId, saved.invite()));
        return InviteResponse.from(saved.invite(), now, null);
    }

    private void deleteOlderInvites(UUID groupId, GroupInvite newest) {
        inviteRepository.deleteOlderInvites(groupId, newest.getChannel(), newest.getRecipient(),
                newest.getInviteId(), newest.getCreatedAt());
    }

    //The group's unused invites, newest first, with expired ones marked
    @Transactional(readOnly = true)
    public List<InviteResponse> openInvites(UUID groupId, UUID requesterId) {
        groupService.findGroupForRole(groupId, requesterId, GroupRole.ADMIN, "see the invites");
        Instant now = Instant.now();
        return inviteRepository.findByGroupGroupIdAndAcceptedAtIsNullOrderByCreatedAtDesc(groupId).stream()
                .map(invite -> InviteResponse.from(invite, now, null))
                .toList();
    }

    //Cancelling deletes the invite, so its link stops working straight away
    @Transactional
    public void cancel(UUID groupId, UUID requesterId, UUID inviteId) {
        groupService.findGroupForChange(groupId, requesterId, GroupRole.ADMIN, "cancel invites");
        GroupInvite invite = inviteRepository.findByInviteIdAndGroupGroupId(inviteId, groupId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Invite not found: " + inviteId));
        inviteRepository.delete(invite);
    }

    //Joins the group with a personal invite link. Opening the same link again after joining just
    //returns the group, so a double click or a reload never shows an error.
    @Transactional
    public Groups accept(String token, UUID userId, String accountEmail, String name) {
        if (token == null || !TOKEN.matcher(token).matches()) {
            throw InviteLinkException.notFound();
        }
        //Locks the group's row before reading the invite. So one link never lets two people in, two people cannot
        //both take the last place, and a link that is being cancelled right now does not work any more.
        String tokenHash = hash(token);
        Groups group = inviteRepository.findGroupIdByTokenHash(tokenHash)
                .flatMap(groupRepository::findByIdForUpdate)
                .orElseThrow(InviteLinkException::notFound);
        GroupInvite invite = inviteRepository.findByTokenHash(tokenHash).orElseThrow(InviteLinkException::notFound);
        Instant now = Instant.now();

        if (invite.isAccepted()) {
            if (userId.equals(invite.getAcceptedBy()) && group.isMember(userId)) {
                return group;
            }
            throw InviteLinkException.used();
        }
        if (invite.isExpired(now)) {
            throw InviteLinkException.expired();
        }
        if (invite.getChannel() == InviteChannel.EMAIL
                && (accountEmail == null || !invite.getRecipient().equalsIgnoreCase(accountEmail.strip()))) {
            throw InviteLinkException.wrongAccount(maskEmail(invite.getRecipient()));
        }

        if (!group.isMember(userId)) {
            if (group.getMembers().size() >= maxMembers) {
                throw new GroupFullException(group.getGroupId(), maxMembers);
            }
            GroupMember joined = group.addMember(userId, name, GroupRole.MEMBER);
            events.publishEvent(new MemberAddedEvent(GroupChange.of(group, joined)));
        }
        invite.accept(userId, now);
        return group;
    }

    //"+91 98765-43210" -> "+919876543210"
    static String normalizePhone(String phone) {
        String digits = phone.replaceAll("[\\s().-]", "");
        if (!PHONE.matcher(digits).matches()) {
            throw badRequest("Enter the phone number with its country code, like +91 98765 43210.");
        }
        return digits;
    }

    //"anjali@example.com" -> "an***@example.com": enough to recognise, without showing it to whoever has the link
    static String maskEmail(String email) {
        int at = email.indexOf('@');
        if (at <= 0) {
            return "***";
        }
        int shown = at <= 2 ? 1 : 2;
        return email.substring(0, shown) + "***" + email.substring(at);
    }

    //32 random bytes: about 10^77 possible links, so they cannot be guessed
    private static String newToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    static String hash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is always available", e);
        }
    }

    private static boolean hasText(String text) {
        return text != null && !text.isBlank();
    }

    private static ResponseStatusException badRequest(String detail) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, detail);
    }

    private record Saved(GroupInvite invite, String groupName) {
    }
}
