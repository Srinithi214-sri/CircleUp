package com.example.circleup.controller;

import java.math.BigDecimal;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.grpc.server.service.GrpcService;

import com.example.circleup.config.CurrentUser;
import com.example.circleup.grpc.ChatMessageNotificationRequest;
import com.example.circleup.grpc.ExpenseCreatedRequest;
import com.example.circleup.grpc.NotificationSenderGrpc;
import com.example.circleup.grpc.NotificationType;
import com.example.circleup.grpc.PaymentCancelledRequest;
import com.example.circleup.grpc.PaymentClaimedRequest;
import com.example.circleup.grpc.PaymentCompletedRequest;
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
    private static final int MAX_NAME_LENGTH = 100;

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

    //The receiver reads "Asha paid you 500.00"; the payer, when someone else marked it,
    //"Your payment of 500.00 to Ravi was marked as paid". Whoever marked it is not notified.
    @Override
    public void paymentCompleted(PaymentCompletedRequest request, StreamObserver<SendNotificationReply> observer) {
        UUID settlementId = parseId("settlement_id", request.getSettlementId());
        UUID groupId = parseId("group_id", request.getGroupId());
        UUID paidBy = parseId("paid_by", request.getPaidBy());
        UUID paidTo = parseId("paid_to", request.getPaidTo());
        if (paidBy.equals(paidTo) || request.getAmountCents() <= 0) {
            throw invalid("paid_by and paid_to must differ and amount_cents must be positive");
        }

        String amount = BigDecimal.valueOf(request.getAmountCents(), 2).toPlainString();
        String toReceiver = nameOrDefault(request.getPayerName(), "A member") + " paid you " + amount;
        String toPayer = "Your payment of " + amount + " to "
                + nameOrDefault(request.getReceiverName(), "a member") + " was marked as paid";

        int count = notificationService.notifyEach(groupId, CurrentUser.id(), NotificationType.PAYMENT.name(),
                settlementId, memberId -> memberId.equals(paidTo) ? toReceiver
                        : memberId.equals(paidBy) ? toPayer
                        : null);

        observer.onNext(SendNotificationReply.newBuilder().setNotifiedCount(count).build());
        observer.onCompleted();
    }

    //Chat unread counts & previews live directly on each group row in chat-service, so this never adds
    //to the bell. It only sends a pop-up to the browsers of people who have CircleUp closed.
    //The debtor says they paid: only the creditor reads "Arun says they paid you \u20B9250".
    //The debtor must be the caller, so nobody can claim a payment on someone else's behalf.
    @Override
    public void paymentClaimed(PaymentClaimedRequest request, StreamObserver<SendNotificationReply> observer) {
        UUID settlementId = parseId("settlement_id", request.getSettlementId());
        UUID groupId = parseId("group_id", request.getGroupId());
        UUID paidBy = parseId("paid_by", request.getPaidBy());
        UUID paidTo = parseId("paid_to", request.getPaidTo());
        requireValidPayment(paidBy, paidTo, request.getAmountCents());
        if (!paidBy.equals(CurrentUser.id())) {
            throw Status.PERMISSION_DENIED.withDescription("paid_by must be the caller").asRuntimeException();
        }

        String message = nameOrDefault(request.getPayerName(), "A member") + " says they paid you "
                + rupees(request.getAmountCents()) + ".";

        int count = notificationService.notifyEach(groupId, paidBy, NotificationType.PAYMENT.name(),
                settlementId, memberId -> memberId.equals(paidTo) ? message : null);

        observer.onNext(SendNotificationReply.newBuilder().setNotifiedCount(count).build());
        observer.onCompleted();
    }

    //The creditor did not confirm a claimed payment: only the debtor reads
    //"Priya did not confirm your payment of \u20B9250. Please verify the payment and try again."
    //The creditor must be the caller, so only they can reject a payment made to them.
    @Override
    public void paymentCancelled(PaymentCancelledRequest request, StreamObserver<SendNotificationReply> observer) {
        UUID settlementId = parseId("settlement_id", request.getSettlementId());
        UUID groupId = parseId("group_id", request.getGroupId());
        UUID paidBy = parseId("paid_by", request.getPaidBy());
        UUID paidTo = parseId("paid_to", request.getPaidTo());
        requireValidPayment(paidBy, paidTo, request.getAmountCents());
        if (!paidTo.equals(CurrentUser.id())) {
            throw Status.PERMISSION_DENIED.withDescription("paid_to must be the caller").asRuntimeException();
        }

        String message = nameOrDefault(request.getReceiverName(), "A member") + " did not confirm your payment of "
                + rupees(request.getAmountCents()) + ". Please verify the payment and try again.";

        int count = notificationService.notifyEach(groupId, paidTo, NotificationType.PAYMENT.name(),
                settlementId, memberId -> memberId.equals(paidBy) ? message : null);

        observer.onNext(SendNotificationReply.newBuilder().setNotifiedCount(count).build());
        observer.onCompleted();
    }

    //Chat unread counts & previews now live directly on each group row in chat-service.
    //Validate the request and return 0 without creating general bell notifications.
    @Override
    public void chatMessageSent(ChatMessageNotificationRequest request,
                                StreamObserver<SendNotificationReply> observer) {
        UUID groupId = parseId("group_id", request.getGroupId());
        Set<UUID> recipientIds = request.getRecipientIdsList().stream()
                .map(id -> parseId("recipient_ids", id))
                .collect(Collectors.toSet());
        String preview = request.getPreview().strip();
        if (!request.getRecipientIdsList().isEmpty() && preview.isEmpty()) {
            throw invalid("preview is required");
        }
        if (preview.length() > MAX_MESSAGE_LENGTH) {
            preview = preview.substring(0, MAX_MESSAGE_LENGTH);
        }

        int count = notificationService.popUpChatMessage(groupId, CurrentUser.id(),
                nameOrDefault(request.getSenderName(), "Someone"), preview, recipientIds);

        observer.onNext(SendNotificationReply.newBuilder().setNotifiedCount(count).build());
        observer.onCompleted();
    }

    private static void requireValidPayment(UUID paidBy, UUID paidTo, long amountCents) {
        if (paidBy.equals(paidTo) || amountCents <= 0) {
            throw invalid("paid_by and paid_to must differ and amount_cents must be positive");
        }
    }

    //\u20B9250 for whole rupees, \u20B9250.50 otherwise
    private static String rupees(long amountCents) {
        BigDecimal amount = BigDecimal.valueOf(amountCents, 2);
        return "\u20B9" + (amountCents % 100 == 0 ? amount.setScale(0).toPlainString() : amount.toPlainString());
    }

    //Names come from group-service through the caller; a long one is cut so every message fits
    private static String nameOrDefault(String name, String fallback) {
        String trimmed = name.strip();
        if (trimmed.isEmpty()) {
            return fallback;
        }
        return trimmed.length() > MAX_NAME_LENGTH ? trimmed.substring(0, MAX_NAME_LENGTH) : trimmed;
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
