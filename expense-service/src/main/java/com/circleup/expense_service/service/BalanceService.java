
package com.circleup.expense_service.service;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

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

    @Transactional(readOnly = true)
    public List<Expense> getGroupExpenses(String groupId) {

        validateGroupId(groupId);

        return expenseRepository.findByGroupId(groupId);
    }

    @Transactional(readOnly = true)
    public Map<String, BigDecimal> calculateBalances(String groupId) {

        validateGroupId(groupId);

        List<Expense> expenses =
                expenseRepository.findByGroupId(groupId);

        Map<String, BigDecimal> balances = new HashMap<>();

        for (Expense expense : expenses) {

            balances.merge(
                    expense.getPaidBy(),
                    expense.getAmount(),
                    BigDecimal::add
            );

            for (ExpenseShare share : expense.getShares()) {

                balances.merge(
                        share.getUserId(),
                        share.getAmount().negate(),
                        BigDecimal::add
                );
            }
        }

        List<Settlement> settlements =
                settlementRepository.findByGroupId(groupId);

        for (Settlement settlement : settlements) {

            if (settlement.getStatus() == SettlementStatus.COMPLETED) {

                balances.merge(
                        settlement.getPaidBy(),
                        settlement.getAmount(),
                        BigDecimal::add
                );

                balances.merge(
                        settlement.getPaidTo(),
                        settlement.getAmount().negate(),
                        BigDecimal::add
                );
            }
        }

        return balances;
    }

    @Transactional(readOnly = true)
    public List<DebtResponse> getSimplifiedDebts(String groupId) {

        validateGroupId(groupId);

        Map<String, BigDecimal> balances =
                calculateBalances(groupId);

        return debtSimplifier.simplifyDebts(groupId, balances);
    }

    private void validateGroupId(String groupId) {

        if (!StringUtils.hasText(groupId)) {
            throw new IllegalArgumentException("Group ID is required");
        }
    }
}
