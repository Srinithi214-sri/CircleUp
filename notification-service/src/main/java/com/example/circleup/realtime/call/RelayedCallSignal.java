package com.example.circleup.realtime.call;

import java.util.UUID;

import tools.jackson.databind.JsonNode;

//A call signal on its way to the other user, with the sender filled in by this service.
//This exact JSON travels through Valkey between copies of the service, and is what the
//receiving browser gets on /user/queue/call:
//  {"fromUserId": "<uuid>", "toUserId": "<uuid>", "kind": "OFFER", "data": <as sent>}
public record RelayedCallSignal(UUID fromUserId, UUID toUserId, CallSignalKind kind, JsonNode data) {
}
