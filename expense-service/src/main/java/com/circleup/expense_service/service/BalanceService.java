
package com.circleup.expense_service.service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import com.circleup.expense_service.dto.BalanceResponse;
import com.circleup.expense_service.dto.DebtResponse;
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

    /**
     * Net balance per member: what they paid (expenses, plus completed payments they made) minus
     * what they owe (their expense shares, plus completed payments they received). Positive: the
     * member is owed money; negative: the member owes money. The balances of a group add up to 0.
     */
    @Transactional(readOnly = true)
    public Map<String, BigDecimal> calculateBalances(String groupId) {

        validateGroupId(groupId);

        Map<String, BigDecimal> balances = new HashMap<>();
        Totals totals = totals(groupId);

        totals.paid().forEach((userId, amount) ->
                balances.merge(userId, amount, BigDecimal::add));
        totals.owed().forEach((userId, amount) ->
                balances.merge(userId, amount.negate(), BigDecimal::add));

        return balances;
    }

    /** The same balances as {@link #calculateBalances}, with each member's totals, ordered by user ID. */
    @Transactional(readOnly = true)
    public List<BalanceResponse> getMemberBalances(String groupId) {

        validateGroupId(groupId);

        Totals totals = totals(groupId);

        Set<String> userIds = new TreeSet<>(totals.paid().keySet());
        userIds.addAll(totals.owed().keySet());

        List<BalanceResponse> result = new ArrayList<>();
        for (String userId : userIds) {
            BigDecimal paid = totals.paid().getOrDefault(userId, BigDecimal.ZERO);
            BigDecimal owed = totals.owed().getOrDefault(userId, BigDecimal.ZERO);

            BalanceResponse balance = new BalanceResponse();
            balance.setUserId(userId);
            balance.setGroupId(groupId);
            balance.setTotalPaid(paid);
            balance.setTotalOwed(owed);
            balance.setNetBalance(paid.subtract(owed));
            result.add(balance);
        }
        return result;
    }

    // What each member paid and owes in the group. Only settled payments count (SETTLED, or the
    // earlier COMPLETED); PENDING, CLAIMED and CANCELLED payments change nothing.
    private record Totals(Map<String, BigDecimal> paid, Map<String, BigDecimal> owed) {
    }

    private Totals totals(String groupId) {

        Map<String, BigDecimal> paid = new HashMap<>();
        Map<String, BigDecimal> owed = new HashMap<>();

        for (Expense expense : expenseRepository.findByGroupId(groupId)) {

            paid.merge(expense.getPaidBy(), expense.getAmount(), BigDecimal::add);

            for (ExpenseShare share : expense.getShares()) {
                owed.merge(share.getUserId(), share.getAmount(), BigDecimal::add);
            }
        }

        for (Settlement settlement : settlementRepository.findByGroupId(groupId)) {

            if (settlement.getStatus().isSettled()) {
                paid.merge(settlement.getPaidBy(), settlement.getAmount(), BigDecimal::add);
                owed.merge(settlement.getPaidTo(), settlement.getAmount(), BigDecimal::add);
            }
        }

        return new Totals(paid, owed);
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
