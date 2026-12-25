package com.example.circleup.events;

import java.util.Map;

import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

//Tells the other services about changes to groups. They are not called directly: group-service
//does not need to know who is listening, and keeps working when they are down.
//
//The messages are a contract between services, like a .proto file. Change them carefully.
//  stream:  circleup:group-events
//  fields:  type    = GROUP_DELETED    groupId = the group's id
//           type    = MEMBER_REMOVED   groupId = the group's id, userId = who left or was removed
@Component
public class GroupEventPublisher {

    public static final String STREAM = "circleup:group-events";

    private final EventBus eventBus;

    public GroupEventPublisher(EventBus eventBus) {
        this.eventBus = eventBus;
    }

    //AFTER_COMMIT: runs only once the delete is really saved. If the transaction fails, nothing is sent.
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void groupDeleted(GroupDeletedEvent event) {
        eventBus.publish(STREAM, Map.of("type", "GROUP_DELETED", "groupId", event.groupId().toString()));
    }

    //Also only once the removal is saved: notification-service then stops that user's live updates
    //for the group and tells their open pages, which take the group off their list.
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void memberRemoved(MemberRemovedEvent event) {
        eventBus.publish(STREAM, Map.of("type", "MEMBER_REMOVED",
                "groupId", event.groupId().toString(),
                "userId", event.userId().toString()));
    }
}
