package com.circleup.expense_service.service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.circleup.expense_service.dto.ExpenseRequest;
import com.circleup.expense_service.dto.ExpenseResponse;
import com.circleup.expense_service.exception.ExpenseNotFoundException;
import com.circleup.expense_service.model.Expense;
import com.circleup.expense_service.repository.ExpenseRepository;

@Service
public class ExpenseService {
     private final ExpenseRepository expenseRepository;
    private final SplitCalculator splitCalculator;

    public ExpenseService(
            ExpenseRepository expenseRepository,
            SplitCalculator splitCalculator) {

        this.expenseRepository = expenseRepository;
        this.splitCalculator = splitCalculator;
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

        expenseRepository.save(expense);

        return convertToResponse(expense);
    }

    // Get an expense by ID
    public ExpenseResponse getExpenseById(String expenseId) {

        Expense expense = expenseRepository.findById(expenseId)
                .orElseThrow(() ->
                        new ExpenseNotFoundException("Expense not found"));

        return convertToResponse(expense);
    }

    // Get all expenses
    public List<ExpenseResponse> getAllExpenses() {

        return expenseRepository.findAll()
                .stream()
                .map(this::convertToResponse)
                .toList();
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

        expense.setShares(
                splitCalculator.calculateSplit(
                        request.getAmount(),
                        request.getSplitType(),
                        request.getShares()
                )
        );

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

    // Convert Expense model into ExpenseResponse DTO
    private ExpenseResponse convertToResponse (Expense expense) {

        ExpenseResponse response = new ExpenseResponse();

        response.setExpenseId(expense.getExpenseId());
        response.setGroupId(expense.getGroupId());
        response.setDescription(expense.getDescription());
        response.setAmount(expense.getAmount());
        response.setPaidBy(expense.getPaidBy());
        response.setSplitType(expense.getSplitType());
        response.setShares(expense.getShares());
        response.setCreatedAt(expense.getCreatedAt());

        return response;
    }
}
