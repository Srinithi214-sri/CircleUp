package com.circleup.expense_service.util;

import java.math.BigDecimal;

/**
 * Money is stored to the cent (NUMERIC(12,2)) and percentages to two decimals (NUMERIC(5,2)).
 * Input with more decimals is rejected, never rounded: rounding it on save would make totals and
 * shares disagree by a cent.
 */
public final class Money {

    /** For {@code @TwoDecimals} on amounts: matches NUMERIC(12,2). */
    public static final int AMOUNT_INTEGER_DIGITS = 10;

    /** For {@code @TwoDecimals} on percentages: matches NUMERIC(5,2). */
    public static final int PERCENTAGE_INTEGER_DIGITS = 3;

    public static final int DECIMALS = 2;

    public static final String AMOUNT_MESSAGE =
            "must have at most 10 whole digits and 2 decimal places";

    public static final String PERCENTAGE_MESSAGE =
            "must have at most 3 whole digits and 2 decimal places";

    private Money() {
    }

    /** True when the value has no more than two meaningful decimals: 10.5 and 10.500 qualify, 10.005 does not. */
    public static boolean hasAtMostTwoDecimals(BigDecimal value) {
        return value.stripTrailingZeros().scale() <= DECIMALS;
    }
}
