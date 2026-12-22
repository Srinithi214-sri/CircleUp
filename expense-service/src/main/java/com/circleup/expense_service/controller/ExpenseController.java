package com.circleup.expense_service.controller;

import java.util.List;

import org.springframework.data.domain.Page;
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

import com.circleup.expense_service.dto.BalanceResponse;
import com.circleup.expense_service.dto.DebtResponse;
import com.circleup.expense_service.dto.ExpenseRequest;
import com.circleup.expense_service.dto.ExpenseResponse;
import com.circleup.expense_service.security.AuthenticatedUser;
import com.circleup.expense_service.service.ExpenseAccessService;

import jakarta.validation.Valid;

// Every operation is checked against group-service for the calling user; see ExpenseAccessService.
@RestController
@RequestMapping("/api/expenses")
public class ExpenseController {

    private final ExpenseAccessService expenseAccessService;

    public ExpenseController(ExpenseAccessService expenseAccessService) {

        this.expenseAccessService = expenseAccessService;
    }

    // Create expense
    @PostMapping
    public ResponseEntity<ExpenseResponse> createExpense(
            @Valid @RequestBody ExpenseRequest request) {

        ExpenseResponse response =
                expenseAccessService.createExpense(request, AuthenticatedUser.current());

        return new ResponseEntity<>(response, HttpStatus.CREATED);
    }

    // Get expense by ID
    @GetMapping("/{expenseId}")
    public ResponseEntity<ExpenseResponse> getExpenseById(
            @PathVariable String expenseId) {

        return ResponseEntity.ok(
                expenseAccessService.getExpenseById(expenseId, AuthenticatedUser.current()));
    }

    // A group's expense history with pagination: newest expense date first, expenses without a
    // date last, then newest created first
    @GetMapping("/group/{groupId}")
    public ResponseEntity<Page<ExpenseResponse>> getGroupExpenses(
            @PathVariable String groupId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {

        if (!HistoryPages.isValid(page, size)) {
            return ResponseEntity.badRequest().build();
        }

        return ResponseEntity.ok(expenseAccessService.getGroupExpenses(
                groupId, HistoryPages.unsorted(page, size), AuthenticatedUser.current()));
    }

    // Update expense
    @PutMapping("/{expenseId}")
    public ResponseEntity<ExpenseResponse> updateExpense(
            @PathVariable String expenseId,
            @Valid @RequestBody ExpenseRequest request) {

        return ResponseEntity.ok(
                expenseAccessService.updateExpense(expenseId, request, AuthenticatedUser.current()));
    }

    // Delete expense
    @DeleteMapping("/{expenseId}")
    public ResponseEntity<Void> deleteExpense(
            @PathVariable String expenseId) {

        expenseAccessService.deleteExpense(expenseId, AuthenticatedUser.current());

        return ResponseEntity.noContent().build();
    }

    // Net balance of each member of a group
    @GetMapping("/group/{groupId}/balances")
    public ResponseEntity<List<BalanceResponse>> getBalances(
            @PathVariable String groupId) {

        return ResponseEntity.ok(
                expenseAccessService.getBalances(groupId, AuthenticatedUser.current()));
    }

    // Get simplified debts for a group: who owes whom
    @GetMapping("/group/{groupId}/debts")
    public ResponseEntity<List<DebtResponse>> getSimplifiedDebts(
            @PathVariable String groupId) {

        return ResponseEntity.ok(
                expenseAccessService.getSimplifiedDebts(groupId, AuthenticatedUser.current()));
    }
}
