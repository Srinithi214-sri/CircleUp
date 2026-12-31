package com.example.circleup.events;

//Raised inside group-service when a group gets another name; the change has the new one.
//GroupEventPublisher passes it on to the other services.
public record GroupRenamedEvent(GroupChange change, String oldName) {
}
