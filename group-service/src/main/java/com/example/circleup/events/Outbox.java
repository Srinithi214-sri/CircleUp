package com.example.circleup.events;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import tools.jackson.databind.json.JsonMapper;

//Messages for the other services that are waiting to be sent, in the outbox_events table.
//
//Saving a change and telling Valkey are two different systems, and either can fail on its own. So the message
//is first saved in our own database, in the same transaction as the change: both are saved, or neither is.
//OutboxRelay then sends it, and keeps trying until that works.
@Component
public class Outbox {

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public Outbox(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    //Call this inside the transaction that makes the change.
    //The message also gets an messageId: it can arrive twice, and that is how a reader notices.
    public void add(String stream, Map<String, String> fields) {
        UUID messageId = UUID.randomUUID();
        Map<String, String> message = new HashMap<>(fields);
        message.put("messageId", messageId.toString());
        jdbc.sql("insert into outbox_events (message_id, stream, fields) values (?, ?, ?)")
                .params(messageId, stream, json.writeValueAsString(message))
                .update();
    }
}
