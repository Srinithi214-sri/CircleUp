package com.example.circleup.events;

//Raised inside group-service when a group is deleted. GroupEventPublisher passes it on to the other services.
public record GroupDeletedEvent(GroupChange change) {
}
