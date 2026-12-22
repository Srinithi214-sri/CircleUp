
package com.circleup.expense_service.service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.circleup.expense_service.dto.ExpenseRequest;
import com.circleup.expense_service.dto.ExpenseResponse;
import com.circleup.expense_service.dto.ExpenseShareResponse;
import com.circleup.expense_service.exception.ExpenseNotFoundException;
import com.circleup.expense_service.model.Expense;
import com.circleup.expense_service.model.ExpenseShare;
import com.circleup.expense_service.repository.ExpenseRepository;

@Service
@Transactional
public class ExpenseService {

    private final ExpenseRepository expenseRepository;
    private final SplitCalculator splitCalculator;

    public ExpenseService(
            ExpenseRepository expenseRepository,
            SplitCalculator splitCalculator) {

        this.expenseRepository = expenseRepository;
        this.splitCalculator = splitCalculator;
    }

    // Set parent Expense for every ExpenseShare
    private void setExpenseForShares(Expense expense) {
        for (ExpenseShare share : expense.getShares()) {
            share.setExpense(expense);
        }
    }

    // Create an expense
    public ExpenseResponse createExpense(ExpenseRequest request) {

        Expense expense = new Expense();

        expense.setExpenseId(UUID.randomUUID().toString());
        expense.setGroupId(request.getGroupId());
        expense.setDescription(request.getDescription());
        expense.setAmount(request.getAmount());
        expense.setPaidBy(request.getPaidBy());
        expense.setSplitType(request.getSplitType());

        expense.setShares(
                splitCalculator.calculateSplit(
                        request.getAmount(),
                        request.getSplitType(),
                        request.getShares()
                )
        );

        expense.setCreatedAt(LocalDateTime.now());

        setExpenseForShares(expense);

        expenseRepository.save(expense);

        return convertToResponse(expense);
    }

    // Get an expense by ID
    @Transactional(readOnly = true)
    public ExpenseResponse getExpenseById(String expenseId) {

        Expense expense = expenseRepository.findById(expenseId)
                .orElseThrow(() ->
                        new ExpenseNotFoundException("Expense not found"));

        return convertToResponse(expense);
    }

    // Get one group's expenses with pagination.
    // (Listing every group's expenses would show them to people outside the group.)
    @Transactional(readOnly = true)
    public Page<ExpenseResponse> getGroupExpenses(String groupId, Pageable pageable) {

        return expenseRepository.findByGroupId(groupId, pageable)
                .map(this::convertToResponse);
    }

    // The group was deleted in group-service, so its expenses point at nothing any more.
    // Returns how many expenses were deleted.
    public int deleteForGroup(String groupId) {

        return expenseRepository.deleteByGroupId(groupId);
    }

    // Update an expense
    public ExpenseResponse updateExpense(
            String expenseId,
            ExpenseRequest request) {

        Expense expense = expenseRepository.findById(expenseId)
                .orElseThrow(() ->
                        new ExpenseNotFoundException("Expense not found"));

        expense.setGroupId(request.getGroupId());
        expense.setDescription(request.getDescription());
        expense.setAmount(request.getAmount());
        expense.setPaidBy(request.getPaidBy());
        expense.setSplitType(request.getSplitType());

        List<ExpenseShare> newShares =
                splitCalculator.calculateSplit(
                        request.getAmount(),
                        request.getSplitType(),
                        request.getShares()
                );

        expense.getShares().clear();

        for (ExpenseShare share : newShares) {
            share.setExpense(expense);
            expense.getShares().add(share);
        }

        expenseRepository.save(expense);

        return convertToResponse(expense);
    }

    // Delete an expense
    public void deleteExpense(String expenseId) {

        if (expenseRepository.findById(expenseId).isEmpty()) {
            throw new ExpenseNotFoundException("Expense not found");
        }

        expenseRepository.deleteById(expenseId);
    }

    // Convert Expense entity into ExpenseResponse DTO
    private ExpenseResponse convertToResponse(Expense expense) {

        ExpenseResponse response = new ExpenseResponse();

        response.setExpenseId(expense.getExpenseId());
        response.setGroupId(expense.getGroupId());
        response.setDescription(expense.getDescription());
        response.setAmount(expense.getAmount());
        response.setPaidBy(expense.getPaidBy());
        response.setSplitType(expense.getSplitType());

        List<ExpenseShareResponse> shareResponses =
                expense.getShares()
                        .stream()
                        .map(share -> {
                            ExpenseShareResponse shareResponse =
                                    new ExpenseShareResponse();

                            shareResponse.setUserId(share.getUserId());
                            shareResponse.setAmount(share.getAmount());
                            shareResponse.setPercentage(share.getPercentage());

                            return shareResponse;
                        })
                        .toList();

        response.setShares(shareResponses);
        response.setCreatedAt(expense.getCreatedAt());

        return response;
    }
}
