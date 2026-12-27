package com.example.circleup.realtime.membership;

import java.util.UUID;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.user.SimpSession;
import org.springframework.messaging.simp.user.SimpSubscription;
import org.springframework.messaging.simp.user.SimpUser;
import org.springframework.messaging.simp.user.SimpUserRegistry;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.stereotype.Component;

import com.example.circleup.realtime.delivery.RealtimeDelivery;
import com.example.circleup.realtime.delivery.RealtimeMessage;

import tools.jackson.databind.json.JsonMapper;

//Ends a user's subscriptions to a group's topic, on this copy of the service, when they leave the group.
//
//Membership is only checked when someone subscribes. Without this, a removed member's open subscription
//would keep receiving the group's messages until they disconnected.
//
//How: it hands the broker the same UNSUBSCRIBE the browser would have sent, then tells the browser
//on /user/queue/updates with a GROUP_ACCESS_ENDED message, so the page can react.
//The message is sent to every connection the user has on this copy, subscribed to the group or not:
//the circles screen only listens on /user/queue/updates, and still has to take the group off its list.
@Component
public class SubscriptionRevoker {

    private final SimpUserRegistry users;
    private final MessageChannel brokerChannel;
    private final RealtimeDelivery delivery;
    private final JsonMapper jsonMapper;

    public SubscriptionRevoker(SimpUserRegistry users,
                               @Qualifier("brokerChannel") MessageChannel brokerChannel,
                               RealtimeDelivery delivery,
                               JsonMapper jsonMapper) {
        this.users = users;
        this.brokerChannel = brokerChannel;
        this.delivery = delivery;
        this.jsonMapper = jsonMapper;
    }

    public void endGroupSubscriptions(UUID groupId, UUID userId) {
        SimpUser user = users.getUser(userId.toString());
        if (user == null) {
            return; //Not connected to this copy
        }

        String topic = RealtimeDelivery.GROUP_TOPIC + groupId;
        for (SimpSession session : user.getSessions()) {
            for (SimpSubscription subscription : session.getSubscriptions()) {
                if (topic.equals(subscription.getDestination())) {
                    unsubscribe(session.getId(), subscription.getId());
                }
            }
        }

        delivery.sendToUser(userId, new RealtimeMessage("GROUP_ACCESS_ENDED",
                jsonMapper.createObjectNode().put("groupId", groupId.toString())));
    }

    private void unsubscribe(String sessionId, String subscriptionId) {
        SimpMessageHeaderAccessor accessor = SimpMessageHeaderAccessor.create(SimpMessageType.UNSUBSCRIBE);
        accessor.setSessionId(sessionId);
        accessor.setSubscriptionId(subscriptionId);
        brokerChannel.send(MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders()));
    }
}
