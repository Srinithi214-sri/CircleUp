package com.example.circleup.events;

//Raised inside group-service when someone joins a group, with its code or with a personal invite.
//GroupEventPublisher passes it on to the other services. The one who joined is the change's actor.
public record MemberAddedEvent(GroupChange change) {
}
