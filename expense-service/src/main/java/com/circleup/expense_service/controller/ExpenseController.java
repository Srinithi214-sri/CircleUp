
package com.circleup.expense_service.controller;

import java.util.ArrayList;
import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.circleup.expense_service.client.GroupAccess;
import com.circleup.expense_service.client.GroupNotifier;
import com.circleup.expense_service.dto.DebtResponse;
import com.circleup.expense_service.dto.ExpenseRequest;
import com.circleup.expense_service.dto.ExpenseResponse;
import com.circleup.expense_service.dto.ExpenseShareRequest;
import com.circleup.expense_service.security.AuthenticatedUser;
import com.circleup.expense_service.service.BalanceService;
import com.circleup.expense_service.service.ExpenseService;

import jakarta.validation.Valid;

// Only members of a group can see or change its expenses: every method asks group-service first (GroupAccess).
// The checks are here, not in ExpenseService, so no database transaction is held open while waiting for group-service.
@RestController
@RequestMapping("/api/expenses")
public class ExpenseController {

    private final ExpenseService expenseService;
    private final BalanceService balanceService;
    private final GroupAccess groupAccess;
    private final GroupNotifier groupNotifier;

    public ExpenseController(
            ExpenseService expenseService,
            BalanceService balanceService,
            GroupAccess groupAccess,
            GroupNotifier groupNotifier) {

        this.expenseService = expenseService;
        this.balanceService = balanceService;
        this.groupAccess = groupAccess;
        this.groupNotifier = groupNotifier;
    }

    // Create expense
    @PostMapping
    public ResponseEntity<ExpenseResponse> createExpense(
            @Valid @RequestBody ExpenseRequest request) {

        // The current user, whoever paid and everyone sharing the cost must all be in the group
        groupAccess.requireMembers(request.getGroupId(), participants(request));

        ExpenseResponse response = expenseService.createExpense(request);

        // After the save, so nobody is told about an expense that failed to save
        groupNotifier.notifyGroup(
                response.getGroupId(),
                AuthenticatedUser.currentUserName() + " added an expense: "
                        + response.getDescription() + " (" + response.getAmount().toPlainString() + ")",
                response.getExpenseId());

        return new ResponseEntity<>(response, HttpStatus.CREATED);
    }

    // Get expense by ID
    @GetMapping("/{expenseId}")
    public ResponseEntity<ExpenseResponse> getExpenseById(
            @PathVariable String expenseId) {

        ExpenseResponse expense = expenseService.getExpenseById(expenseId);
        groupAccess.requireMember(expense.getGroupId());

        return ResponseEntity.ok(expense);
    }

    // Get one group's expenses with pagination: GET /api/expenses?groupId=...&page=0&size=10
    @GetMapping
    public ResponseEntity<Page<ExpenseResponse>> getGroupExpenses(
            @RequestParam String groupId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {

        if (page < 0 || size < 1 || size > 100) {
            return ResponseEntity.badRequest().build();
        }

        groupAccess.requireMember(groupId);

        Pageable pageable = PageRequest.of(
                page,
                size,
                Sort.by(Sort.Direction.DESC, "createdAt")
        );

        return ResponseEntity.ok(
                expenseService.getGroupExpenses(groupId, pageable));
    }

    // Update expense
    @PutMapping("/{expenseId}")
    public ResponseEntity<ExpenseResponse> updateExpense(
            @PathVariable String expenseId,
            @Valid @RequestBody ExpenseRequest request) {

        String currentGroup = expenseService.getExpenseById(expenseId).getGroupId();
        // Moving it to another group: the user must be in both groups
        if (!currentGroup.equals(request.getGroupId())) {
            groupAccess.requireMember(currentGroup);
        }
        groupAccess.requireMembers(request.getGroupId(), participants(request));

        return ResponseEntity.ok(
                expenseService.updateExpense(expenseId, request));
    }

    // Delete expense
    @DeleteMapping("/{expenseId}")
    public ResponseEntity<Void> deleteExpense(
            @PathVariable String expenseId) {

        groupAccess.requireMember(expenseService.getExpenseById(expenseId).getGroupId());
        expenseService.deleteExpense(expenseId);

        return ResponseEntity.noContent().build();
    }

    // Get simplified debts for a group
    @GetMapping("/group/{groupId}/debts")
    public ResponseEntity<List<DebtResponse>> getSimplifiedDebts(
            @PathVariable String groupId) {

        groupAccess.requireMember(groupId);

        return ResponseEntity.ok(
                balanceService.getSimplifiedDebts(groupId));
    }

    // Everyone the expense is about: who paid, and who shares the cost
    private static List<String> participants(ExpenseRequest request) {
        List<String> participants = new ArrayList<>();
        participants.add(request.getPaidBy());
        if (request.getShares() != null) {
            for (ExpenseShareRequest share : request.getShares()) {
                participants.add(share.getUserId());
            }
        }
        return participants;
    }
}
