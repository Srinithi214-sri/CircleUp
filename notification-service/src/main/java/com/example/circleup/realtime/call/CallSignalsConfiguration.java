package com.example.circleup.realtime.call;

import java.nio.charset.StandardCharsets;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

//Listens on Valkey's circleup:call-signals channel and hands each signal to CallSignalRelay.
//The container reconnects by itself when Valkey restarts; the WebSockets stay open meanwhile.
//Turned off in the tests (circleup.events.enabled=false).
@Configuration
@ConditionalOnProperty(name = "circleup.events.enabled", havingValue = "true", matchIfMissing = true)
public class CallSignalsConfiguration {

    @Bean
    public RedisMessageListenerContainer callSignalsListener(RedisConnectionFactory connectionFactory,
                                                             CallSignalRelay relay) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        //Try to reconnect every 5 seconds while Valkey is down
        container.setRecoveryInterval(5_000);
        container.addMessageListener(
                (message, pattern) -> relay.deliverFromValkey(new String(message.getBody(), StandardCharsets.UTF_8)),
                new ChannelTopic(CallSignalPublisher.CHANNEL));
        return container;
    }
}
