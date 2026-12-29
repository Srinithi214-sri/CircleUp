package com.example.circleup.events;

import java.util.UUID;

//Raised inside group-service when someone leaves a group or is removed from it.
//GroupEventPublisher passes it on to the other services.
//The change's actor is whoever removed them, or themselves when they left.
public record MemberRemovedEvent(GroupChange change, UUID userId, String name) {
}
