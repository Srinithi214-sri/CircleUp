package com.example.circleup.events;

import java.util.UUID;

//Raised inside group-service when someone joins a group, with its code or with a personal invite.
//GroupEventPublisher passes it on to the other services.
public record MemberAddedEvent(UUID groupId, UUID userId, String name) {
}
