package com.example.circleup.realtime.call;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

//Gets a call signal to the right browser, whichever copy of this service it is connected to.
//
//  send():    the copy that received the signal publishes it on Valkey
//  deliver(): every copy hears it (CallSignalsConfiguration) and passes it to the target user's
//             /user/queue/call. Only the copy that holds a connection for that user actually delivers;
//             on the others there is nobody to send it to, and nothing happens.
@Component
public class CallSignalRelay {

    //A browser subscribes to /user/queue/call to receive call signals
    public static final String USER_QUEUE = "/queue/call";

    private static final Logger log = LoggerFactory.getLogger(CallSignalRelay.class);

    private final CallSignalPublisher publisher;
    private final SimpMessagingTemplate messaging;
    private final JsonMapper jsonMapper;

    public CallSignalRelay(CallSignalPublisher publisher, SimpMessagingTemplate messaging, JsonMapper jsonMapper) {
        this.publisher = publisher;
        this.messaging = messaging;
        this.jsonMapper = jsonMapper;
    }

    public void send(RelayedCallSignal signal) {
        try {
            publisher.publish(signal);
        } catch (RuntimeException e) {
            //Valkey is down. Deliver directly, which still works when both people are on this copy.
            log.warn("Could not publish a call signal to Valkey, delivering on this copy only: {}", e.getMessage());
            deliver(signal);
        }
    }

    public void deliver(RelayedCallSignal signal) {
        messaging.convertAndSendToUser(signal.toUserId().toString(), USER_QUEUE, signal);
    }

    //A message from the circleup:call-signals channel
    public void deliverFromValkey(String json) {
        RelayedCallSignal signal;
        try {
            signal = jsonMapper.readValue(json, RelayedCallSignal.class);
        } catch (JacksonException e) {
            log.warn("Skipping a call signal from Valkey that cannot be read");
            return;
        }
        if (signal.toUserId() != null) {
            deliver(signal);
        }
    }
}
