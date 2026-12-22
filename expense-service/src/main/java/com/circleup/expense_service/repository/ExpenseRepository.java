package com.circleup.expense_service.repository;

import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.circleup.expense_service.model.Expense;

public interface ExpenseRepository extends JpaRepository<Expense, String> {

    List<Expense> findByGroupId(String groupId);

    // One page of a group's expenses
    Page<Expense> findByGroupId(String groupId, Pageable pageable);

    List<Expense> findByPaidBy(String paidBy);

    List<Expense> findByGroupIdOrderByCreatedAtDesc(String groupId);

    // One DELETE statement for all of them, instead of loading each row first. Returns how many were deleted.
    // Their expense_shares go too: the database deletes them (ON DELETE CASCADE in V1__create_expense_tables.sql).
    @Modifying
    @Query("delete from Expense e where e.groupId = :groupId")
    int deleteByGroupId(@Param("groupId") String groupId);
}
