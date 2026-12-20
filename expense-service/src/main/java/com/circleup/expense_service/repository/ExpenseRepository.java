package com.circleup.expense_service.repository;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Repository;
import com.circleup.expense_service.model.Expense;

@Repository
public class ExpenseRepository {
     private final Map<String, Expense> expenses = new HashMap<>();

    public Expense save(Expense expense) {
        expenses.put(expense.getExpenseId(), expense);
        return expense;
    }

    public Optional<Expense> findById(String expenseId) {
        return Optional.ofNullable(expenses.get(expenseId));
    }

    public List<Expense> findAll() {
        return List.copyOf(expenses.values());
    }

    public void deleteById(String expenseId) {
        expenses.remove(expenseId);
    }
}
