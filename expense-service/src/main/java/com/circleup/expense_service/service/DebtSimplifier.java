
package com.circleup.expense_service.service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import com.circleup.expense_service.dto.DebtResponse;

@Service
public class DebtSimplifier {

    public List<DebtResponse> simplifyDebts(
            String groupId,
            Map<String, BigDecimal> balances) {

        List<DebtResponse> result = new ArrayList<>();

        if (balances == null || balances.isEmpty()) {
            return result;
        }

        if (groupId == null || groupId.isBlank()) {
            throw new IllegalArgumentException("Group ID is required");
        }

        BigDecimal totalBalance = BigDecimal.ZERO;

        for (Map.Entry<String, BigDecimal> entry : balances.entrySet()) {

            if (entry.getKey() == null || entry.getValue() == null) {
                throw new IllegalArgumentException(
                        "User ID and balance cannot be null"
                );
            }

            totalBalance = totalBalance.add(entry.getValue());
        }

        if (totalBalance.compareTo(BigDecimal.ZERO) != 0) {
            throw new IllegalArgumentException(
                    "Total group balances must equal zero"
            );
        }

        List<String> users = new ArrayList<>();
        List<BigDecimal> amounts = new ArrayList<>();

        List<Integer> creditors = new ArrayList<>();
        List<Integer> debtors = new ArrayList<>();

        for (Map.Entry<String, BigDecimal> entry : balances.entrySet()) {

            users.add(entry.getKey());
            amounts.add(entry.getValue());

            int index = users.size() - 1;

            if (entry.getValue().compareTo(BigDecimal.ZERO) > 0) {
                creditors.add(index);
            } else if (entry.getValue().compareTo(BigDecimal.ZERO) < 0) {
                debtors.add(index);
            }
        }

        int i = 0;
        int j = 0;

        while (i < debtors.size() && j < creditors.size()) {

            int debtorIndex = debtors.get(i);
            int creditorIndex = creditors.get(j);

            BigDecimal debtAmount = amounts.get(debtorIndex).abs();
            BigDecimal creditAmount = amounts.get(creditorIndex);

            BigDecimal payment = debtAmount.min(creditAmount);

            DebtResponse simplified = new DebtResponse();

            simplified.setGroupId(groupId);
            simplified.setDebtorId(users.get(debtorIndex));
            simplified.setCreditorId(users.get(creditorIndex));
            simplified.setAmount(payment);

            result.add(simplified);

            amounts.set(
                    debtorIndex,
                    amounts.get(debtorIndex).add(payment)
            );

            amounts.set(
                    creditorIndex,
                    amounts.get(creditorIndex).subtract(payment)
            );

            if (amounts.get(debtorIndex).compareTo(BigDecimal.ZERO) == 0) {
                i++;
            }

            if (amounts.get(creditorIndex).compareTo(BigDecimal.ZERO) == 0) {
                j++;
            }
        }

        return result;
    }
}
