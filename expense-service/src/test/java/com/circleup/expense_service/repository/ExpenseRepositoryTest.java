package com.circleup.expense_service.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;

import com.circleup.expense_service.enums.SettlementStatus;
import com.circleup.expense_service.enums.SplitType;
import com.circleup.expense_service.model.Expense;
import com.circleup.expense_service.model.ExpenseShare;
import com.circleup.expense_service.model.Settlement;

import jakarta.persistence.EntityManager;

// The repository queries on a real database (H2), with the tables Flyway creates from db/migration
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
class ExpenseRepositoryTest {

    private final String deletedGroup = UUID.randomUUID().toString();
    private final String otherGroup = UUID.randomUUID().toString();

    @Autowired
    private ExpenseRepository expenseRepository;

    @Autowired
    private SettlementRepository settlementRepository;

    @Autowired
    private EntityManager entityManager;

    @Test
    void deletingAGroupRemovesItsExpensesSharesAndSettlementsOnly() {
        saveExpense(deletedGroup, 2);
        saveExpense(otherGroup, 1);
        saveSettlement(deletedGroup);
        saveSettlement(otherGroup);

        assertThat(expenseRepository.deleteByGroupId(deletedGroup)).isEqualTo(1);
        assertThat(settlementRepository.deleteByGroupId(deletedGroup)).isEqualTo(1);
        entityManager.clear();

        assertThat(expenseRepository.findByGroupId(deletedGroup)).isEmpty();
        assertThat(expenseRepository.findByGroupId(otherGroup)).hasSize(1);
        assertThat(settlementRepository.findByGroupId(deletedGroup)).isEmpty();
        assertThat(settlementRepository.findByGroupId(otherGroup)).hasSize(1);
        // The database removed the deleted expense's shares itself (ON DELETE CASCADE)
        Number shares = (Number) entityManager.createNativeQuery("select count(*) from expense_shares").getSingleResult();
        assertThat(shares.intValue()).isEqualTo(1);
    }

    @Test
    void listsOnePageOfOneGroupsExpenses() {
        saveExpense(deletedGroup, 1);
        saveExpense(deletedGroup, 1);
        saveExpense(deletedGroup, 1);
        saveExpense(otherGroup, 1);

        var page = expenseRepository.findByGroupId(deletedGroup, PageRequest.of(0, 2));

        assertThat(page.getContent()).hasSize(2);
        assertThat(page.getTotalElements()).isEqualTo(3);
        assertThat(page.getContent()).allMatch(expense -> expense.getGroupId().equals(deletedGroup));
    }

    private void saveExpense(String groupId, int shareCount) {
        Expense expense = new Expense();
        expense.setExpenseId(UUID.randomUUID().toString());
        expense.setGroupId(groupId);
        expense.setDescription("Dinner");
        expense.setAmount(new BigDecimal("90.00"));
        expense.setPaidBy(UUID.randomUUID().toString());
        expense.setSplitType(SplitType.EQUAL);
        expense.setCreatedAt(LocalDateTime.now());
        for (int i = 0; i < shareCount; i++) {
            expense.getShares().add(new ExpenseShare(null, expense, UUID.randomUUID().toString(),
                    new BigDecimal("10.00"), null));
        }
        expenseRepository.saveAndFlush(expense);
    }

    private void saveSettlement(String groupId) {
        Settlement settlement = new Settlement();
        settlement.setSettlementId(UUID.randomUUID().toString());
        settlement.setGroupId(groupId);
        settlement.setPaidBy(UUID.randomUUID().toString());
        settlement.setPaidTo(UUID.randomUUID().toString());
        settlement.setAmount(new BigDecimal("10.00"));
        settlement.setStatus(SettlementStatus.PENDING);
        settlement.setCreatedAt(LocalDateTime.now());
        settlementRepository.saveAndFlush(settlement);
    }
}
