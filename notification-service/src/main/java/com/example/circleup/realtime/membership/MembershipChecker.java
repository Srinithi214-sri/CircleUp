package com.example.circleup.realtime.membership;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.example.circleup.realtime.security.StompPrincipal;

//Decides whether a user may subscribe to a group's topic, asking group-service and remembering "yes" answers.
//
//Why a cache: a browser subscribes again after every reconnect and on every page that shows a group,
//and asking group-service each time would make it busy for nothing. Only "yes" is remembered, and only
//for a short time (circleup.realtime.membership-cache-ttl), so someone who joins a group is let in at once.
//GroupAccessListener empties it early when a group is deleted or someone is removed.
@Component
public class MembershipChecker {

    public enum Result { MEMBER, NOT_MEMBER, UNAVAILABLE }

    private static final Logger log = LoggerFactory.getLogger(MembershipChecker.class);

    //Above this many entries, old ones are cleared out when a new one is added
    private static final int TIDY_ABOVE = 10_000;

    private record Key(UUID groupId, UUID userId) {
    }

    private final GroupMembershipClient groups;
    private final Duration ttl;
    private final Clock clock;
    //When each "yes" stops counting
    private final Map<Key, Instant> members = new ConcurrentHashMap<>();

    public MembershipChecker(GroupMembershipClient groups,
                             @Value("${circleup.realtime.membership-cache-ttl:60s}") Duration ttl) {
        this.groups = groups;
        this.ttl = ttl;
        this.clock = Clock.systemUTC();
    }

    public Result check(UUID groupId, StompPrincipal user) {
        Key key = new Key(groupId, user.userId());
        Instant now = clock.instant();
        Instant until = members.get(key);
        if (until != null && until.isAfter(now)) {
            return Result.MEMBER;
        }

        boolean member;
        try {
            member = groups.isMember(groupId, user.userId(), user.token());
        } catch (RuntimeException e) {
            //Refuse when in doubt: better a "try again" than letting a stranger read a group's messages
            log.warn("Could not ask group-service whether {} is in group {}: {}", user.userId(), groupId,
                    e.getMessage());
            return Result.UNAVAILABLE;
        }

        if (member) {
            remember(key, now.plus(ttl), now);
            return Result.MEMBER;
        }
        members.remove(key);
        return Result.NOT_MEMBER;
    }

    //GROUP_DELETED: nobody is in this group any more
    public void forgetGroup(UUID groupId) {
        members.keySet().removeIf(key -> key.groupId().equals(groupId));
    }

    //MEMBER_REMOVED: this user is no longer in this group
    public void forgetMember(UUID groupId, UUID userId) {
        members.remove(new Key(groupId, userId));
    }

    private void remember(Key key, Instant until, Instant now) {
        if (members.size() > TIDY_ABOVE) {
            members.values().removeIf(expiry -> !expiry.isAfter(now));
        }
        members.put(key, until);
    }
}
