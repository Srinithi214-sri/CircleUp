
package com.circleup.expense_service.service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.circleup.expense_service.dto.ExpenseRequest;
import com.circleup.expense_service.dto.ExpenseResponse;
import com.circleup.expense_service.dto.ExpenseShareResponse;
import com.circleup.expense_service.exception.ExpenseNotFoundException;
import com.circleup.expense_service.exception.RecordChangedException;
import com.circleup.expense_service.model.Expense;
import com.circleup.expense_service.model.ExpenseShare;
import com.circleup.expense_service.repository.ExpenseRepository;

// Persistence and split logic only. Who may do what is decided in ExpenseAccessService, which
// calls group-service outside these transactions and then calls the methods here.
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

    // Create an expense, recording who created it
    public ExpenseResponse createExpense(ExpenseRequest request, UUID createdBy) {

        Expense expense = new Expense();

        expense.setExpenseId(UUID.randomUUID().toString());
        expense.setCreatedBy(Objects.requireNonNull(createdBy, "createdBy"));
        expense.setGroupId(request.getGroupId());
        expense.setDescription(request.getDescription());
        expense.setAmount(request.getAmount());
        expense.setExpenseDate(request.getExpenseDate());
        expense.setNote(request.getNote());
        expense.setCategory(request.getCategory());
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

    // One page of a group's expense history: newest expense date first, undated expenses last,
    // then newest created first (see ExpenseRepository#findGroupHistory). Paging and totals come
    // from the database. The pageable only gives page and size.
    @Transactional(readOnly = true)
    public Page<ExpenseResponse> getGroupExpenses(String groupId, Pageable pageable) {

        return expenseRepository.findGroupHistory(groupId, pageable)
                .map(this::convertToResponse);
    }

    // What decides who may see or change an expense
    @Transactional(readOnly = true)
    public Optional<ExpenseAccess> findExpenseAccess(String expenseId) {

        return expenseRepository.findById(expenseId)
                .map(expense -> new ExpenseAccess(
                        expense.getExpenseId(), expense.getGroupId(), expense.getCreatedBy()));
    }

    // Update an expense. expected is what the permission check was based on; if the stored
    // expense no longer matches it, nothing is changed.
    public ExpenseResponse updateExpense(
            String expenseId,
            ExpenseRequest request,
            ExpenseAccess expected) {

        Expense expense = expenseRepository.findById(expenseId)
                .orElseThrow(() ->
                        new ExpenseNotFoundException("Expense not found"));

        requireUnchanged(expense, expected);

        expense.setGroupId(request.getGroupId());
        expense.setDescription(request.getDescription());
        expense.setAmount(request.getAmount());
        expense.setExpenseDate(request.getExpenseDate());
        expense.setNote(request.getNote());
        expense.setCategory(request.getCategory());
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

    // Delete an expense, if it still matches what the permission check was based on
    public void deleteExpense(String expenseId, ExpenseAccess expected) {

        Expense expense = expenseRepository.findById(expenseId)
                .orElseThrow(() ->
                        new ExpenseNotFoundException("Expense not found"));

        requireUnchanged(expense, expected);

        expenseRepository.deleteById(expenseId);
    }

    private static void requireUnchanged(Expense expense, ExpenseAccess expected) {
        if (!Objects.equals(expense.getGroupId(), expected.groupId())
                || !Objects.equals(expense.getCreatedBy(), expected.createdBy())) {
            throw new RecordChangedException();
        }
    }

    // Convert Expense entity into ExpenseResponse DTO
    private ExpenseResponse convertToResponse(Expense expense) {

        ExpenseResponse response = new ExpenseResponse();

        response.setExpenseId(expense.getExpenseId());
        response.setGroupId(expense.getGroupId());
        response.setDescription(expense.getDescription());
        response.setAmount(expense.getAmount());
        response.setExpenseDate(expense.getExpenseDate());
        response.setNote(expense.getNote());
        response.setCategory(expense.getCategory());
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
