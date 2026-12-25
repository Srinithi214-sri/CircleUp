package com.example.config;

import com.example.chat.grpc.ChatPollServiceGrpc;
import com.example.circleup.grpc.GroupMembershipGrpc;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.grpc.client.ImportGrpcClients;

@Configuration
@ImportGrpcClients(target = "groups", types = GroupMembershipGrpc.GroupMembershipBlockingStub.class)
@ImportGrpcClients(target = "chat", types = ChatPollServiceGrpc.ChatPollServiceBlockingStub.class)
public class GrpcClientConfiguration {

    @Bean(destroyMethod = "shutdown")
    public ExecutorService chatPollPublisherExecutor() {
        return Executors.newFixedThreadPool(2, runnable -> {
            Thread thread = new Thread(runnable, "chat-poll-publisher");
            thread.setDaemon(true);
            return thread;
        });
    }
}
