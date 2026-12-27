package com.example.circleup.realtime.delivery;

import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.stream.StreamListener;
import org.springframework.stereotype.Component;

import com.example.circleup.realtime.membership.MembershipChecker;
import com.example.circleup.realtime.membership.SubscriptionRevoker;

//Reads group-service's events (see its GroupEventPublisher) so remembered memberships do not outlive the truth.
//Not to be confused with events/GroupEventListener, which reads the same stream to delete notifications:
//see ValkeyStreamsConfiguration for why there are two readers.
//  GROUP_DELETED  (groupId)          forget every "yes" for that group
//  MEMBER_REMOVED (groupId, userId)  forget that user's "yes", end their subscription to the group's topic,
//                                    and tell their open pages (GROUP_ACCESS_ENDED). Sent when someone leaves
//                                    or is removed, so they stop receiving the group's messages straight away.
@Component
public class GroupAccessListener implements StreamListener<String, MapRecord<String, String, String>> {

    public static final String STREAM = "circleup:group-events";

    private static final Logger log = LoggerFactory.getLogger(GroupAccessListener.class);

    private final MembershipChecker membershipChecker;
    private final SubscriptionRevoker subscriptionRevoker;

    public GroupAccessListener(MembershipChecker membershipChecker, SubscriptionRevoker subscriptionRevoker) {
        this.membershipChecker = membershipChecker;
        this.subscriptionRevoker = subscriptionRevoker;
    }

    @Override
    public void onMessage(MapRecord<String, String, String> message) {
        Map<String, String> fields = message.getValue();
        try {
            switch (String.valueOf(fields.get("type"))) {
                case "GROUP_DELETED" -> membershipChecker.forgetGroup(UUID.fromString(fields.get("groupId")));
                case "MEMBER_REMOVED" -> {
                    UUID groupId = UUID.fromString(fields.get("groupId"));
                    UUID userId = UUID.fromString(fields.get("userId"));
                    membershipChecker.forgetMember(groupId, userId);
                    subscriptionRevoker.endGroupSubscriptions(groupId, userId);
                }
                default -> {
                    //Any other type is not for this service, so it is skipped
                }
            }
        } catch (IllegalArgumentException | NullPointerException e) {
            log.error("Skipping a group event that cannot be read: {}", fields, e);
        }
    }
}
