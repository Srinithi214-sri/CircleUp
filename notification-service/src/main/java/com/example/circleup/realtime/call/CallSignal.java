package com.example.circleup.realtime.call;

import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import tools.jackson.databind.JsonNode;

//What a browser sends to /app/call.signal:
//  {"toUserId": "<uuid>", "kind": "OFFER", "data": <any JSON>}
//Any other field is ignored, including a "fromUserId": who sent it always comes from the connection's token.
@JsonIgnoreProperties(ignoreUnknown = true)
public record CallSignal(UUID toUserId, CallSignalKind kind, JsonNode data) {
}
