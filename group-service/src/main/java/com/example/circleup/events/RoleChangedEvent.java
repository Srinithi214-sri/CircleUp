package com.example.circleup.events;

import java.util.UUID;

import com.example.circleup.model.GroupRole;

//Raised inside group-service when a member becomes the owner, an admin, or a normal member again.
//GroupEventPublisher passes it on to the other services.
public record RoleChangedEvent(GroupChange change, UUID userId, String name, GroupRole role) {
}
