package com.example.circleup.events;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.example.circleup.service.NotificationService;

//Notifies people when a group itself changes: who is in it, its name, its owner or admins, or that it is gone.
//Whoever made the change is not notified. The fields come from group-service (see its GroupEventPublisher).
@Component
public class GroupChangeNotifier {

    //Not in notification.proto: no service sends this type, it is only made here
    public static final String TYPE = "GROUP";

    private final NotificationService notificationService;

    public GroupChangeNotifier(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    public void onEvent(Map<String, String> fields) {
        String members = fields.get("members");
        if (members == null) {
            return; //Sent by a group-service from before it told who is in the group
        }
        Set<UUID> recipients = Arrays.stream(members.split(",")).filter(id -> !id.isBlank())
                .map(UUID::fromString).collect(Collectors.toCollection(HashSet::new));
        UUID groupId = UUID.fromString(fields.get("groupId"));
        UUID actorId = UUID.fromString(fields.get("actorId"));
        String group = fields.get("groupName");
        String actor = nameOrSomeone(fields.get("actorName"));
        String name = nameOrSomeone(fields.get("name"));
        //Who joined, was removed or got another role; null when it is about the group as a whole
        UUID subject = fields.get("userId") == null ? null : UUID.fromString(fields.get("userId"));

        String forSubject = null;
        String forOthers = null;
        switch (String.valueOf(fields.get("type"))) {
            case "MEMBER_ADDED" -> forOthers = name + " joined " + group;
            case "MEMBER_REMOVED" -> {
                if (actorId.equals(subject)) {
                    forOthers = name + " left " + group;
                } else {
                    recipients.add(subject); //No longer a member, but they should know
                    forSubject = actor + " removed you from " + group;
                    forOthers = actor + " removed " + name + " from " + group;
                }
            }
            case "GROUP_RENAMED" -> forOthers = actor + " renamed " + fields.get("oldName") + " to " + group;
            case "GROUP_DELETED" -> forOthers = actor + " deleted " + group;
            case "ROLE_CHANGED" -> {
                switch (String.valueOf(fields.get("role"))) {
                    case "OWNER" -> {
                        forSubject = actor + " made you the owner of " + group;
                        forOthers = actor + " made " + name + " the owner of " + group;
                    }
                    //Only interesting to the person themselves
                    case "ADMIN" -> forSubject = actor + " made you an admin of " + group;
                    default -> forSubject = "You are no longer an admin of " + group;
                }
            }
            default -> {
                return; //Calls, for example: those have their own ringing
            }
        }

        String toSubject = forSubject;
        String toOthers = forOthers;
        notificationService.notifyUsers(recipients, groupId, actorId, TYPE, null,
                userId -> userId.equals(subject) ? toSubject : toOthers);
    }

    private static String nameOrSomeone(String name) {
        return name == null || name.isBlank() ? "Someone" : name;
    }
}
