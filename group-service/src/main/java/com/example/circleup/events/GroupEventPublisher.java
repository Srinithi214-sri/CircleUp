package com.example.circleup.events;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

//Tells the other services about changes to groups. They are not called directly: group-service
//does not need to know who is listening, and keeps working when they are down.
//
//The messages are a contract between services, like a .proto file. Change them carefully.
//  stream:  circleup:group-events
//  every message has:  groupId, groupName, actorId and actorName (who did it), and
//                      members = the ids of everyone in the group after the change, separated by commas
//                                (for GROUP_DELETED: who was in it)
//  type    = GROUP_DELETED
//  type    = GROUP_RENAMED    oldName = the name before (groupName is the new one)
//  type    = MEMBER_ADDED     userId = who joined, name = their name
//  type    = MEMBER_REMOVED   userId = who left or was removed, name = their name,
//                             removedBy = who removed them ("" if they left)
//  type    = ROLE_CHANGED     userId = whose role changed, name = their name, role = OWNER, ADMIN or MEMBER
//                             (a new OWNER means the actor handed the group over)
//A name is "" when it is not known.
//
//AFTER_COMMIT: every method runs only once the change is really saved. If the transaction fails, nothing is sent.
@Component
public class GroupEventPublisher {

    public static final String STREAM = "circleup:group-events";

    private final EventBus eventBus;

    public GroupEventPublisher(EventBus eventBus) {
        this.eventBus = eventBus;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void groupDeleted(GroupDeletedEvent event) {
        publish("GROUP_DELETED", event.change(), Map.of());
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void groupRenamed(GroupRenamedEvent event) {
        publish("GROUP_RENAMED", event.change(), Map.of("oldName", event.oldName()));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void memberAdded(MemberAddedEvent event) {
        publish("MEMBER_ADDED", event.change(), about(event.change().actorId(), event.change().actorName()));
    }

    //notification-service then also stops that user's live updates for the group
    //and tells their open pages, which take the group off their list.
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void memberRemoved(MemberRemovedEvent event) {
        Map<String, String> fields = about(event.userId(), event.name());
        boolean left = event.userId().equals(event.change().actorId());
        fields.put("removedBy", left ? "" : orEmpty(event.change().actorName()));
        publish("MEMBER_REMOVED", event.change(), fields);
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void roleChanged(RoleChangedEvent event) {
        Map<String, String> fields = about(event.userId(), event.name());
        fields.put("role", event.role().name());
        publish("ROLE_CHANGED", event.change(), fields);
    }

    private void publish(String type, GroupChange change, Map<String, String> more) {
        Map<String, String> fields = new HashMap<>(more);
        fields.put("type", type);
        fields.put("groupId", change.groupId().toString());
        fields.put("groupName", change.groupName());
        fields.put("actorId", change.actorId().toString());
        fields.put("actorName", orEmpty(change.actorName()));
        fields.put("members", change.memberIds().stream().map(UUID::toString).collect(Collectors.joining(",")));
        eventBus.publish(STREAM, fields);
    }

    private static Map<String, String> about(UUID userId, String name) {
        Map<String, String> fields = new HashMap<>();
        fields.put("userId", userId.toString());
        fields.put("name", orEmpty(name));
        return fields;
    }

    private static String orEmpty(String text) {
        return text == null ? "" : text;
    }
}
