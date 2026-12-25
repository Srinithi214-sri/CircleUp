package com.example.circleup.events;

import java.util.UUID;

//Raised inside group-service when someone leaves a group or is removed from it.
//GroupEventPublisher passes it on to the other services.
public record MemberRemovedEvent(UUID groupId, UUID userId) {
}
