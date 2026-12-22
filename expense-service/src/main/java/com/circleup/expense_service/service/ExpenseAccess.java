package com.circleup.expense_service.service;

import java.util.UUID;

/**
 * The properties of a stored expense that decide who may see or change it. Read before
 * asking group-service, then checked again inside the write transaction.
 *
 * @param createdBy null for expenses created before Flyway V2
 */
public record ExpenseAccess(String expenseId, String groupId, UUID createdBy) {
}
