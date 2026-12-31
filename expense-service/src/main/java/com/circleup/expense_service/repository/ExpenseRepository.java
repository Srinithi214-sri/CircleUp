package com.circleup.expense_service.repository;

import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.circleup.expense_service.model.Expense;

public interface ExpenseRepository extends JpaRepository<Expense, String> {

    /** The order of a group's expense history: see {@link #findGroupHistory}. */
    String GROUP_HISTORY_ORDER =
            "e.expenseDate DESC NULLS LAST, e.createdAt DESC, e.expenseId ASC";

    /** Every expense of the group, for balance and debt calculations. */
    List<Expense> findByGroupId(String groupId);

    /**
     * One page of the group's expense history, paged by the database. Newest expense date first;
     * expenses without a date (stored before Flyway V3) last; then newest created first; the ID
     * last, so pages never overlap. The order is fixed here: pass an unsorted Pageable.
     */
    @Query(value = "SELECT e FROM Expense e WHERE e.groupId = :groupId ORDER BY " + GROUP_HISTORY_ORDER,
            countQuery = "SELECT COUNT(e) FROM Expense e WHERE e.groupId = :groupId")
    Page<Expense> findGroupHistory(@Param("groupId") String groupId, Pageable pageable);
}
