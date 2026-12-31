package com.example.chat.notification;

import java.time.Duration;
import java.util.Collection;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.grpc.client.ImportGrpcClients;
import org.springframework.stereotype.Component;

import com.example.circleup.grpc.ChatMessageNotificationRequest;
import com.example.circleup.grpc.NotificationSenderGrpc;

import io.grpc.Metadata;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.MetadataUtils;

/** Calls notification-service's NotificationSender.ChatMessageSent RPC, forwarding the sender's Bearer JWT. */
@Component
@ImportGrpcClients(target = "notifications", types = NotificationSenderGrpc.NotificationSenderBlockingStub.class)
public class GrpcChatNotificationClient implements ChatNotificationClient {
    private static final Logger log = LoggerFactory.getLogger(GrpcChatNotificationClient.class);

    private static final Metadata.Key<String> AUTHORIZATION =
            Metadata.Key.of("Authorization", Metadata.ASCII_STRING_MARSHALLER);

    private final NotificationSenderGrpc.NotificationSenderBlockingStub baseStub;
    private final long deadlineMillis;

    public GrpcChatNotificationClient(NotificationSenderGrpc.NotificationSenderBlockingStub baseStub,
                                      @Value("${chat.grpc.deadline:2s}") Duration deadline) {
        this.baseStub = baseStub;
        this.deadlineMillis = deadline.toMillis();
    }

    @Override
    public void notifyChatMessage(UUID groupId,
                                  String senderName,
                                  String preview,
                                  Collection<UUID> recipientIds,
                                  String accessToken) {
        if (recipientIds == null || recipientIds.isEmpty()) {
            return;
        }
        try {
            Metadata headers = new Metadata();
            headers.put(AUTHORIZATION, "Bearer " + accessToken);
            baseStub.withDeadlineAfter(deadlineMillis, TimeUnit.MILLISECONDS)
                    .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers))
                    .chatMessageSent(ChatMessageNotificationRequest.newBuilder()
                            .setGroupId(groupId.toString())
                            .setSenderName(senderName == null ? "" : senderName)
                            .setPreview(preview == null ? "" : preview)
                            .addAllRecipientIds(recipientIds.stream().map(UUID::toString).toList())
                            .build());
        } catch (StatusRuntimeException exception) {
            log.warn("Could not notify offline members for group {} ({}): {}",
                    groupId, exception.getStatus().getCode(), exception.getStatus().getDescription());
        }
    }
}
