package com.example.circleup.realtime.delivery;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.stream.StreamListener;
import org.springframework.stereotype.Component;

//Receives each message other services add to circleup:realtime-events, and hands it to RealtimeDelivery.
//
//The messages are a contract between services, like a .proto file (the README explains it for teammates):
//  stream:  circleup:realtime-events
//  fields:  type    = what happened, e.g. CHAT_MESSAGE or EXPENSE_ADDED (passed to the browser as it is)
//           target  = group:<groupId> or user:<userId>
//           payload = a JSON string (passed to the browser as it is)
@Component
public class RealtimeStreamListener implements StreamListener<String, MapRecord<String, String, String>> {

    public static final String STREAM = "circleup:realtime-events";

    private static final Logger log = LoggerFactory.getLogger(RealtimeStreamListener.class);

    private final RealtimeDelivery delivery;

    public RealtimeStreamListener(RealtimeDelivery delivery) {
        this.delivery = delivery;
    }

    @Override
    public void onMessage(MapRecord<String, String, String> message) {
        try {
            delivery.deliver(message.getValue());
        } catch (RuntimeException e) {
            //One bad message must not stop the stream: log it and carry on with the next
            log.error("Could not deliver realtime event {}", message.getId(), e);
        }
    }
}
