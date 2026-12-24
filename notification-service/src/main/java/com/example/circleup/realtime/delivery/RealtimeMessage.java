package com.example.circleup.realtime.delivery;

import tools.jackson.databind.JsonNode;

//What a browser receives on /topic/groups/{groupId} and /user/queue/updates:
//  {"type": "CHAT_MESSAGE", "payload": { ...exactly what the publishing service put in "payload"... }}
public record RealtimeMessage(String type, JsonNode payload) {
}
