package com.circleup.call_service;

import java.nio.charset.StandardCharsets;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

// LiveKit calls this when someone enters or leaves a room (LiveKit Cloud > Settings > Webhooks, with the address
// https://<the gateway>/calls/livekit/webhook). There is no user behind it, so there is no login token: LiveKit
// signs every message with our API secret instead.
//
// The message is only a hint to look now. What is true is always asked from LiveKit itself, so it doesn't matter
// if messages arrive late, twice or in the wrong order.
@RestController
public class LiveKitWebhookController {

    static final String PATH = "/calls/livekit/webhook";

    private final LiveKitTokens tokens;
    private final CallRecordRepository calls;
    private final CallService callService;
    private final JsonMapper json;

    public LiveKitWebhookController(LiveKitTokens tokens, CallRecordRepository calls, CallService callService,
                                    JsonMapper json) {
        this.tokens = tokens;
        this.calls = calls;
        this.callService = callService;
        this.json = json;
    }

    @PostMapping(PATH)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void received(@RequestHeader(name = "Authorization", required = false) String signature,
                         @RequestBody byte[] body) {
        if (!tokens.signedByLiveKit(signature, body)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Not signed by LiveKit");
        }
        String room;
        try {
            JsonNode message = json.readTree(new String(body, StandardCharsets.UTF_8));
            room = message.path("room").path("name").asString("");
        } catch (JacksonException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Not JSON");
        }
        calls.findByRoomNameAndStatus(room, CallRecord.STATUS_ACTIVE).ifPresent(callService::checkRoom);
    }
}
