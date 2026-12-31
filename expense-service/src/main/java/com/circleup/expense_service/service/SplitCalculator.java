
package com.circleup.expense_service.service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Service;

import com.circleup.expense_service.dto.ExpenseShareRequest;
import com.circleup.expense_service.enums.SplitType;
import com.circleup.expense_service.model.ExpenseShare;
import com.circleup.expense_service.util.Money;

@Service
public class SplitCalculator {

    public List<ExpenseShare> calculateSplit(
            BigDecimal totalAmount,
            SplitType splitType,
            List<ExpenseShareRequest> shares) {

        if (totalAmount == null ||
                totalAmount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException(
                    "Amount must be greater than zero");
        }

        if (!Money.hasAtMostTwoDecimals(totalAmount)) {
            throw new IllegalArgumentException(
                    "Amount must have at most 2 decimal places");
        }

        if (splitType == null || shares == null || shares.isEmpty()) {
            throw new IllegalArgumentException(
                    "Split type and participants are required");
        }

        // Validate participant IDs and prevent duplicates.
        Set<String> userIds = new HashSet<>();

        for (ExpenseShareRequest share : shares) {
            if (share == null || share.getUserId() == null ||
                    share.getUserId().isBlank()) {
                throw new IllegalArgumentException(
                        "Participant user ID is required");
            }

            if (!userIds.add(share.getUserId())) {
                throw new IllegalArgumentException(
                        "Duplicate participants are not allowed");
            }
        }

        List<ExpenseShare> result = new ArrayList<>();

        switch (splitType) {

            case EQUAL: {
                long[] weights = new long[shares.size()];
                java.util.Arrays.fill(weights, 1);

                long[] cents = allocateCents(hundredths(totalAmount), weights, shares.size());

                for (int i = 0; i < shares.size(); i++) {
                    ExpenseShare newShare = new ExpenseShare();
                    newShare.setUserId(shares.get(i).getUserId());
                    newShare.setAmount(BigDecimal.valueOf(cents[i], 2));
                    newShare.setPercentage(null);

                    result.add(newShare);
                }
                break;
            }

            case EXACT:
                BigDecimal exactTotal = BigDecimal.ZERO;

                for (ExpenseShareRequest share : shares) {

                    if (share.getAmount() == null ||
                            share.getAmount().compareTo(BigDecimal.ZERO) < 0) {
                        throw new IllegalArgumentException(
                                "Invalid exact share amount");
                    }

                    if (!Money.hasAtMostTwoDecimals(share.getAmount())) {
                        throw new IllegalArgumentException(
                                "Exact share amounts must have at most 2 decimal places");
                    }

                    exactTotal = exactTotal.add(share.getAmount());

                    ExpenseShare newShare = new ExpenseShare();
                    newShare.setUserId(share.getUserId());
                    newShare.setAmount(share.getAmount());
                    newShare.setPercentage(null);

                    result.add(newShare);
                }

                if (exactTotal.compareTo(totalAmount) != 0) {
                    throw new IllegalArgumentException(
                            "Exact shares must equal total amount");
                }
                break;

            case PERCENTAGE: {
                BigDecimal percentageTotal = BigDecimal.ZERO;

                for (ExpenseShareRequest share : shares) {

                    if (share.getPercentage() == null ||
                            share.getPercentage().compareTo(BigDecimal.ZERO) < 0) {
                        throw new IllegalArgumentException(
                                "Invalid percentage");
                    }

                    if (!Money.hasAtMostTwoDecimals(share.getPercentage())) {
                        throw new IllegalArgumentException(
                                "Percentages must have at most 2 decimal places");
                    }

                    percentageTotal = percentageTotal.add(
                            share.getPercentage());
                }

                if (percentageTotal.compareTo(
                        BigDecimal.valueOf(100)) != 0) {
                    throw new IllegalArgumentException(
                            "Percentages must total 100");
                }

                // Percentages in hundredths of a percent; together they are exactly 10000
                long[] weights = new long[shares.size()];
                for (int i = 0; i < shares.size(); i++) {
                    weights[i] = hundredths(shares.get(i).getPercentage());
                }

                long[] cents = allocateCents(hundredths(totalAmount), weights, 10_000);

                for (int i = 0; i < shares.size(); i++) {
                    ExpenseShare newShare = new ExpenseShare();
                    newShare.setUserId(shares.get(i).getUserId());
                    newShare.setAmount(BigDecimal.valueOf(cents[i], 2));
                    newShare.setPercentage(shares.get(i).getPercentage());

                    result.add(newShare);
                }
                break;
            }

            default:
                throw new IllegalArgumentException(
                        "Unsupported split type");
        }

        return result;
    }

    /**
     * Splits a total (in cents) in proportion to the weights, which add up to {@code denominator}.
     * Every share first gets its exact value rounded down to the cent, so the shares can never add
     * up to more than the total, and none is ever negative. The cents left over (fewer than the
     * number of shares) are then given out one each, first to the shares that lost the most in
     * rounding; between equal ones, to the later participants. The result always adds up to the
     * total exactly, and equal shares differ by at most one cent.
     */
    static long[] allocateCents(long totalCents, long[] weights, long denominator) {
        int n = weights.length;
        long[] cents = new long[n];
        long[] remainders = new long[n];
        long allocated = 0;

        for (int i = 0; i < n; i++) {
            long exact = Math.multiplyExact(totalCents, weights[i]);
            cents[i] = exact / denominator;
            remainders[i] = exact % denominator;
            allocated += cents[i];
        }

        long leftover = totalCents - allocated;

        Integer[] order = new Integer[n];
        for (int i = 0; i < n; i++) {
            order[i] = i;
        }
        java.util.Arrays.sort(order, (a, b) -> remainders[a] != remainders[b]
                ? Long.compare(remainders[b], remainders[a])
                : Integer.compare(b, a));

        for (int k = 0; k < leftover; k++) {
            cents[order[k]]++;
        }
        return cents;
    }

    // The value in hundredths (cents, or hundredths of a percent). Exact: callers have already
    // checked the value has at most two decimals
    private static long hundredths(BigDecimal value) {
        return value.setScale(2).unscaledValue().longValueExact();
    }
}
