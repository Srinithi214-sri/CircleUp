
package com.circleup.expense_service.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

import com.circleup.expense_service.model.Expense;

public interface ExpenseRepository extends JpaRepository<Expense, String> {

    List<Expense> findByGroupId(String groupId);

    List<Expense> findByPaidBy(String paidBy);

    List<Expense> findByGroupIdOrderByCreatedAtDesc(String groupId);
}
