package com.circleup.expense_service.service;

import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.grpc.client.ImportGrpcClients;
import org.springframework.grpc.client.interceptor.security.BearerTokenAuthenticationInterceptor;
import org.springframework.stereotype.Component;

import com.circleup.expense_service.dto.ExpenseResponse;
import com.circleup.expense_service.dto.ExpenseShareResponse;
import com.circleup.expense_service.dto.SettlementResponse;
import com.circleup.expense_service.group.GroupView;
import com.circleup.expense_service.security.Caller;
import com.example.circleup.grpc.ExpenseCreatedRequest;
import com.example.circleup.grpc.NotificationSenderGrpc;
import com.example.circleup.grpc.PaymentCompletedRequest;

// Tells notification-service over gRPC about a new expense or a payment marked as paid.
// "notifications" is the name used in application.properties for its address.
@Component
@ImportGrpcClients(target = "notifications", types = NotificationSenderGrpc.NotificationSenderBlockingStub.class)
public class NotificationClient {

    private static final Logger log = LoggerFactory.getLogger(NotificationClient.class);

    private final NotificationSenderGrpc.NotificationSenderBlockingStub notifications;

    public NotificationClient(NotificationSenderGrpc.NotificationSenderBlockingStub notifications) {
        this.notifications = notifications;
    }

    // Call only after the expense is saved. Never throws: the expense exists whatever happens here.
    // The caller's token is sent along, as with group-service; notification-service checks it.
    public void expenseCreated(ExpenseResponse expense, Caller caller) {
        try {
            ExpenseCreatedRequest request = ExpenseCreatedRequest.newBuilder()
                    .setExpenseId(expense.getExpenseId())
                    .setGroupId(expense.getGroupId())
                    .setCreatorId(caller.userId().toString())
                    .setTitle(expense.getDescription())
                    .setAmountCents(expense.getAmount().movePointRight(2).longValueExact())
                    .addAllParticipantIds(expense.getShares().stream().map(ExpenseShareResponse::getUserId).toList())
                    .build();
            notifications.withInterceptors(new BearerTokenAuthenticationInterceptor(caller.token()))
                    .withDeadlineAfter(2, TimeUnit.SECONDS)
                    .expenseCreated(request);
        } catch (RuntimeException e) {
            log.warn("ExpenseCreated notification failed for expense {}: {}", expense.getExpenseId(), e.toString());
        }
    }

    // Call only after the payment is marked as paid. Never throws, like expenseCreated.
    // The names come from group-service and are only used in the notification text.
    public void paymentCompleted(SettlementResponse settlement, GroupView group, Caller caller) {
        try {
            PaymentCompletedRequest request = PaymentCompletedRequest.newBuilder()
                    .setSettlementId(settlement.getSettlementId())
                    .setGroupId(settlement.getGroupId())
                    .setPaidBy(settlement.getPaidBy())
                    .setPaidTo(settlement.getPaidTo())
                    .setAmountCents(settlement.getAmount().movePointRight(2).longValueExact())
                    .setPayerName(group.nameOf(settlement.getPaidBy()))
                    .setReceiverName(group.nameOf(settlement.getPaidTo()))
                    .build();
            notifications.withInterceptors(new BearerTokenAuthenticationInterceptor(caller.token()))
                    .withDeadlineAfter(2, TimeUnit.SECONDS)
                    .paymentCompleted(request);
        } catch (RuntimeException e) {
            log.warn("PaymentCompleted notification failed for settlement {}: {}",
                    settlement.getSettlementId(), e.toString());
        }
    }
}
