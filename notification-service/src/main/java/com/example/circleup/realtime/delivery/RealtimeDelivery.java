package com.example.circleup.realtime.delivery;

import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

//Turns one message from the circleup:realtime-events stream into a WebSocket message for the browsers.
//
//It only reaches the connections on this copy of the service. That is enough, because every copy reads
//the whole stream (see ValkeyStreamsConfiguration): whichever copy holds a browser delivers to it.
@Component
public class RealtimeDelivery {

    //Where a browser receives messages meant for it alone (it subscribes to /user/queue/updates)
    public static final String USER_QUEUE = "/queue/updates";
    public static final String GROUP_TOPIC = "/topic/groups/";

    private static final Logger log = LoggerFactory.getLogger(RealtimeDelivery.class);

    private final SimpMessagingTemplate messaging;
    private final JsonMapper jsonMapper;

    public RealtimeDelivery(SimpMessagingTemplate messaging, JsonMapper jsonMapper) {
        this.messaging = messaging;
        this.jsonMapper = jsonMapper;
    }

    //fields: type, target and payload, as the publishing service wrote them (see the README)
    public void deliver(Map<String, String> fields) {
        String type = fields.get("type");
        String target = fields.get("target");
        String payload = fields.get("payload");
        if (type == null || type.isBlank() || target == null || payload == null) {
            log.warn("Skipping a realtime event without type, target or payload: {}", fields);
            return;
        }

        JsonNode body;
        try {
            body = jsonMapper.readTree(payload);
        } catch (JacksonException e) {
            //A broken message will not get better, and passing it on would break the browser's JSON parsing
            log.warn("Skipping realtime event {} for {}: its payload is not JSON", type, target);
            return;
        }

        RealtimeMessage message = new RealtimeMessage(type, body);
        if (target.startsWith("group:")) {
            UUID groupId = parseId(target.substring("group:".length()));
            if (groupId != null) {
                messaging.convertAndSend(GROUP_TOPIC + groupId, message);
                return;
            }
        } else if (target.startsWith("user:")) {
            UUID userId = parseId(target.substring("user:".length()));
            if (userId != null) {
                sendToUser(userId, message);
                return;
            }
        }
        log.warn("Skipping realtime event {}: target must be group:<uuid> or user:<uuid>, not {}", type, target);
    }

    //Reaches every connection that user has open (phone and laptop, for example)
    public void sendToUser(UUID userId, RealtimeMessage message) {
        messaging.convertAndSendToUser(userId.toString(), USER_QUEUE, message);
    }

    private static UUID parseId(String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
