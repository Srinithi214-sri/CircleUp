package com.example.circleup.controller;

import java.math.BigDecimal;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.grpc.server.service.GrpcService;

import com.example.circleup.config.CurrentUser;
import com.example.circleup.grpc.ExpenseCreatedRequest;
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

    //Only participants who are group members are notified, never the creator
    @Override
    public void expenseCreated(ExpenseCreatedRequest request, StreamObserver<SendNotificationReply> observer) {
        UUID expenseId = parseId("expense_id", request.getExpenseId());
        UUID groupId = parseId("group_id", request.getGroupId());
        UUID creatorId = parseId("creator_id", request.getCreatorId());
        Set<UUID> participantIds = request.getParticipantIdsList().stream()
                .map(id -> parseId("participant_ids", id))
                .collect(Collectors.toSet());
        if (!creatorId.equals(CurrentUser.id())) {
            throw Status.PERMISSION_DENIED.withDescription("creator_id must be the caller").asRuntimeException();
        }
        if (request.getTitle().isBlank() || request.getAmountCents() <= 0) {
            throw invalid("title is required and amount_cents must be positive");
        }

        //e.g. "New expense: Dinner (90.00)"; a long title is cut so the message fits
        String prefix = "New expense: ";
        String suffix = " (" + BigDecimal.valueOf(request.getAmountCents(), 2).toPlainString() + ")";
        String title = request.getTitle().strip();
        int room = MAX_MESSAGE_LENGTH - prefix.length() - suffix.length();
        String message = prefix + (title.length() > room ? title.substring(0, room) : title) + suffix;

        int count = notificationService.notifyMembers(
                groupId, creatorId, NotificationType.EXPENSE.name(), message, expenseId, participantIds::contains);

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
