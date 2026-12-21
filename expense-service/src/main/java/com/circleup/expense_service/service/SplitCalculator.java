
package com.circleup.expense_service.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Service;

import com.circleup.expense_service.dto.ExpenseShareRequest;
import com.circleup.expense_service.enums.SplitType;
import com.circleup.expense_service.model.ExpenseShare;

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

            case EQUAL:
                BigDecimal equalShare = totalAmount.divide(
                        BigDecimal.valueOf(shares.size()),
                        2,
                        RoundingMode.HALF_UP);

                BigDecimal allocated = BigDecimal.ZERO;

                for (int i = 0; i < shares.size(); i++) {

                    BigDecimal amount = (i == shares.size() - 1)
                            ? totalAmount.subtract(allocated)
                            : equalShare;

                    ExpenseShare newShare = new ExpenseShare();
                    newShare.setUserId(shares.get(i).getUserId());
                    newShare.setAmount(amount);
                    newShare.setPercentage(null);

                    result.add(newShare);
                    allocated = allocated.add(amount);
                }
                break;

            case EXACT:
                BigDecimal exactTotal = BigDecimal.ZERO;

                for (ExpenseShareRequest share : shares) {

                    if (share.getAmount() == null ||
                            share.getAmount().compareTo(BigDecimal.ZERO) < 0) {
                        throw new IllegalArgumentException(
                                "Invalid exact share amount");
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

            case PERCENTAGE:
                BigDecimal percentageTotal = BigDecimal.ZERO;
                BigDecimal percentageAllocated = BigDecimal.ZERO;

                for (int i = 0; i < shares.size(); i++) {

                    ExpenseShareRequest share = shares.get(i);

                    if (share.getPercentage() == null ||
                            share.getPercentage().compareTo(BigDecimal.ZERO) < 0) {
                        throw new IllegalArgumentException(
                                "Invalid percentage");
                    }

                    percentageTotal = percentageTotal.add(
                            share.getPercentage());

                    BigDecimal amount = (i == shares.size() - 1)
                            ? totalAmount.subtract(percentageAllocated)
                            : totalAmount.multiply(share.getPercentage())
                                    .divide(
                                            BigDecimal.valueOf(100),
                                            2,
                                            RoundingMode.HALF_UP);

                    ExpenseShare newShare = new ExpenseShare();
                    newShare.setUserId(share.getUserId());
                    newShare.setAmount(amount);
                    newShare.setPercentage(share.getPercentage());

                    result.add(newShare);
                    percentageAllocated = percentageAllocated.add(amount);
                }

                if (percentageTotal.compareTo(
                        BigDecimal.valueOf(100)) != 0) {
                    throw new IllegalArgumentException(
                            "Percentages must total 100");
                }
                break;

            default:
                throw new IllegalArgumentException(
                        "Unsupported split type");
        }

        return result;
    }
}
