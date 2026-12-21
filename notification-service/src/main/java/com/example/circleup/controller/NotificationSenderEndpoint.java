package com.example.circleup.controller;

import java.util.UUID;

import org.springframework.grpc.server.service.GrpcService;

import com.example.circleup.config.CurrentUser;
import com.example.circleup.grpc.NotificationSenderGrpc;
import com.example.circleup.grpc.NotificationType;
import com.example.circleup.grpc.SendNotificationReply;
import com.example.circleup.grpc.SendNotificationRequest;
import com.example.circleup.service.NotificationService;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;

//For the other services: answers the gRPC calls described in notification.proto.
//Spring Boot checks the caller's JWT before this method runs.
@GrpcService
public class NotificationSenderEndpoint extends NotificationSenderGrpc.NotificationSenderImplBase {

    private static final int MAX_MESSAGE_LENGTH = 500;

    private final NotificationService notificationService;

    public NotificationSenderEndpoint(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @Override
    public void sendNotification(SendNotificationRequest request, StreamObserver<SendNotificationReply> observer) {
        UUID groupId = parseId("group_id", request.getGroupId());
        UUID referenceId = request.hasReferenceId() ? parseId("reference_id", request.getReferenceId()) : null;
        NotificationType type = request.getType();
        //UNRECOGNIZED: the caller uses a newer notification.proto than we do
        if (type == NotificationType.NOTIFICATION_TYPE_UNSPECIFIED || type == NotificationType.UNRECOGNIZED) {
            throw invalid("type is missing or unknown");
        }
        if (request.getMessage().isBlank() || request.getMessage().length() > MAX_MESSAGE_LENGTH) {
            throw invalid("message must have 1 to " + MAX_MESSAGE_LENGTH + " characters");
        }

        int count = notificationService.notifyGroup(
                groupId, CurrentUser.id(), type.name(), request.getMessage(), referenceId);

        observer.onNext(SendNotificationReply.newBuilder().setNotifiedCount(count).build());
        observer.onCompleted();
    }

    private static UUID parseId(String field, String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            throw invalid(field + " is not a UUID");
        }
    }

    private static StatusRuntimeException invalid(String reason) {
        return Status.INVALID_ARGUMENT.withDescription(reason).asRuntimeException();
    }
}
