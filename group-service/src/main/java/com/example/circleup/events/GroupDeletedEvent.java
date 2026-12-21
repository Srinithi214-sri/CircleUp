package com.example.circleup.events;

import java.util.UUID;

//Raised inside group-service when a group is deleted. GroupEventPublisher passes it on to the other services.
public record GroupDeletedEvent(UUID groupId) {
}
