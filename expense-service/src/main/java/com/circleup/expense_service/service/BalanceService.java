package com.circleup.expense_service.service;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import com.circleup.expense_service.dto.DebtResponse;
import com.circleup.expense_service.enums.SettlementStatus;
import com.circleup.expense_service.model.Expense;
import com.circleup.expense_service.model.ExpenseShare;
import com.circleup.expense_service.model.Settlement;
import com.circleup.expense_service.repository.ExpenseRepository;
import com.circleup.expense_service.repository.SettlementRepository;

@Service
public class BalanceService {

    private final ExpenseRepository expenseRepository;
    private final DebtSimplifier debtSimplifier;
    private final SettlementRepository settlementRepository;

    public BalanceService(
            ExpenseRepository expenseRepository,
            DebtSimplifier debtSimplifier,
            SettlementRepository settlementRepository) {

        this.expenseRepository = expenseRepository;
        this.debtSimplifier = debtSimplifier;
        this.settlementRepository = settlementRepository;
    }

    public List<Expense> getGroupExpenses(String groupId) {

        return expenseRepository.findAll()
                .stream()
                .filter(expense -> expense.getGroupId().equals(groupId))
                .toList();
    }
   public Map<String, BigDecimal> calculateBalances(String groupId) {

    List<Expense> expenses = getGroupExpenses(groupId);

    Map<String, BigDecimal> balances = new HashMap<>();

    for (Expense expense : expenses) {

        // Add the full amount to the person who paid
        balances.merge(
                expense.getPaidBy(),
                expense.getAmount(),
                BigDecimal::add
        );

        // Subtract each participant's share
        for (ExpenseShare share : expense.getShares()) {

            balances.merge(
                    share.getUserId(),
                    share.getAmount().negate(),
                    BigDecimal::add
            );
        }
    }
    // Consider completed settlements
List<Settlement> settlements = settlementRepository.findAll();

for (Settlement settlement : settlements) {

    if (settlement.getGroupId().equals(groupId)
            && settlement.getStatus() == SettlementStatus.COMPLETED) {

        // The person who paid moves closer to zero debt
        balances.merge(
                settlement.getPaidBy(),
                settlement.getAmount(),
                BigDecimal::add
        );

        // The person who received payment moves closer to zero credit
        balances.merge(
                settlement.getPaidTo(),
                settlement.getAmount().negate(),
                BigDecimal::add
        );
    }
}
    return balances;
}
   public List<DebtResponse> getSimplifiedDebts(String groupId) {
    Map<String, BigDecimal> balances = calculateBalances(groupId);
    return debtSimplifier.simplifyDebts(groupId, balances);
}
}