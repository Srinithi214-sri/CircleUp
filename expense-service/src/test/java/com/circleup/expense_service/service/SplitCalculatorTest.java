package com.circleup.expense_service.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import com.circleup.expense_service.dto.ExpenseShareRequest;
import com.circleup.expense_service.enums.SplitType;
import com.circleup.expense_service.model.ExpenseShare;

class SplitCalculatorTest {

    private final SplitCalculator splitCalculator = new SplitCalculator();

    // ---------- helpers ----------

    private static BigDecimal bd(String value) {
        return new BigDecimal(value);
    }

    private static ExpenseShareRequest participant(String userId) {
        return share(userId, null, null);
    }

    private static ExpenseShareRequest exact(String userId, String amount) {
        return share(userId, amount, null);
    }

    private static ExpenseShareRequest percent(String userId, String percentage) {
        return share(userId, null, percentage);
    }

    private static ExpenseShareRequest share(String userId, String amount, String percentage) {
        ExpenseShareRequest request = new ExpenseShareRequest();
        request.setUserId(userId);
        request.setAmount(amount == null ? null : bd(amount));
        request.setPercentage(percentage == null ? null : bd(percentage));
        return request;
    }

    private static BigDecimal sum(List<ExpenseShare> shares) {
        return shares.stream()
                .map(ExpenseShare::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    // ---------- EQUAL ----------

    @Nested
    class EqualSplit {

        @Test
        void twoParticipants() {
            List<ExpenseShare> shares = splitCalculator.calculateSplit(
                    bd("50.00"), SplitType.EQUAL,
                    List.of(participant("alice"), participant("bob")));

            assertThat(shares)
                    .extracting(ExpenseShare::getUserId, ExpenseShare::getAmount, ExpenseShare::getPercentage)
                    .containsExactly(
                            tuple("alice", bd("25.00"), null),
                            tuple("bob", bd("25.00"), null));
            assertThat(sum(shares)).isEqualByComparingTo("50.00");
        }

        @Test
        void threeParticipantsEvenlyDivisible() {
            List<ExpenseShare> shares = splitCalculator.calculateSplit(
                    bd("90.00"), SplitType.EQUAL,
                    List.of(participant("alice"), participant("bob"), participant("carol")));

            assertThat(shares)
                    .extracting(ExpenseShare::getUserId, ExpenseShare::getAmount, ExpenseShare::getPercentage)
                    .containsExactly(
                            tuple("alice", bd("30.00"), null),
                            tuple("bob", bd("30.00"), null),
                            tuple("carol", bd("30.00"), null));
            assertThat(sum(shares)).isEqualByComparingTo("90.00");
        }

        @Test
        void roundingDownGivesRemainderToLastParticipant() {
            // 10.00 / 3 = 3.333... -> 3.33, 3.33, last gets 10.00 - 6.66 = 3.34
            List<ExpenseShare> shares = splitCalculator.calculateSplit(
                    bd("10.00"), SplitType.EQUAL,
                    List.of(participant("alice"), participant("bob"), participant("carol")));

            assertThat(shares)
                    .extracting(ExpenseShare::getUserId, ExpenseShare::getAmount)
                    .containsExactly(
                            tuple("alice", bd("3.33")),
                            tuple("bob", bd("3.33")),
                            tuple("carol", bd("3.34")));
            assertThat(sum(shares)).isEqualByComparingTo("10.00");
        }

        @Test
        void leftoverCentsGoToTheLastParticipantsOneEach() {
            // 200.00 / 3 = 66.666... -> 66.66 each, 2 cents left over -> one each to the last two
            // (previously 66.67, 66.67, 66.66: rounding up first can overshoot the total, see
            // tinyTotalAmongManyNeverGivesANegativeShare)
            List<ExpenseShare> shares = splitCalculator.calculateSplit(
                    bd("200.00"), SplitType.EQUAL,
                    List.of(participant("alice"), participant("bob"), participant("carol")));

            assertThat(shares)
                    .extracting(ExpenseShare::getAmount)
                    .containsExactly(bd("66.66"), bd("66.67"), bd("66.67"));
            assertThat(sum(shares)).isEqualByComparingTo("200.00");
        }

        @Test
        void remainderLargerThanOneCentIsSpreadOneCentEach() {
            // 20.00 / 6 = 3.333... -> 3.33 each, 2 cents left over -> 3.34 for the last two
            // (previously the last participant alone got 3.35)
            List<ExpenseShareRequest> requests = new ArrayList<>();
            for (int i = 1; i <= 6; i++) {
                requests.add(participant("user-" + i));
            }

            List<ExpenseShare> shares =
                    splitCalculator.calculateSplit(bd("20.00"), SplitType.EQUAL, requests);

            assertThat(shares).hasSize(6);
            assertThat(shares)
                    .extracting(ExpenseShare::getAmount)
                    .containsExactly(bd("3.33"), bd("3.33"), bd("3.33"), bd("3.33"), bd("3.34"), bd("3.34"));
            assertThat(sum(shares)).isEqualByComparingTo("20.00");
        }

        @Test
        void tinyTotalAmongManyNeverGivesANegativeShare() {
            // 0.05 among 10: previously nine shares of 0.01 and a last share of -0.04
            List<ExpenseShareRequest> requests = new ArrayList<>();
            for (int i = 1; i <= 10; i++) {
                requests.add(participant("user-" + i));
            }

            List<ExpenseShare> shares =
                    splitCalculator.calculateSplit(bd("0.05"), SplitType.EQUAL, requests);

            assertThat(shares)
                    .extracting(ExpenseShare::getAmount)
                    .containsExactly(bd("0.00"), bd("0.00"), bd("0.00"), bd("0.00"), bd("0.00"),
                            bd("0.01"), bd("0.01"), bd("0.01"), bd("0.01"), bd("0.01"));
            assertThat(sum(shares)).isEqualByComparingTo("0.05");
        }

        @Test
        void oneCentAmongThree() {
            List<ExpenseShare> shares = splitCalculator.calculateSplit(
                    bd("0.01"), SplitType.EQUAL,
                    List.of(participant("alice"), participant("bob"), participant("carol")));

            assertThat(shares)
                    .extracting(ExpenseShare::getAmount)
                    .containsExactly(bd("0.00"), bd("0.00"), bd("0.01"));
        }

        @Test
        void totalWithTrailingZerosSplitsLikeTheSameValue() {
            List<ExpenseShare> shares = splitCalculator.calculateSplit(
                    bd("10.000"), SplitType.EQUAL,
                    List.of(participant("alice"), participant("bob"), participant("carol")));

            assertThat(shares)
                    .extracting(ExpenseShare::getAmount)
                    .containsExactly(bd("3.33"), bd("3.33"), bd("3.34"));
        }

        @Test
        void everyTotalAndGroupSizeBalancesToTheCentWithoutNegativeShares() {
            // 0.01 to 3.00 in steps of a cent, 1 to 25 participants
            for (int totalCents = 1; totalCents <= 300; totalCents++) {
                BigDecimal total = BigDecimal.valueOf(totalCents, 2);
                for (int size = 1; size <= 25; size++) {
                    List<ExpenseShareRequest> requests = new ArrayList<>();
                    for (int i = 0; i < size; i++) {
                        requests.add(participant("user-" + i));
                    }

                    List<ExpenseShare> shares = splitCalculator.calculateSplit(total, SplitType.EQUAL, requests);

                    assertThat(sum(shares)).as("%s among %d", total, size).isEqualByComparingTo(total);
                    BigDecimal min = shares.stream().map(ExpenseShare::getAmount).min(BigDecimal::compareTo).get();
                    BigDecimal max = shares.stream().map(ExpenseShare::getAmount).max(BigDecimal::compareTo).get();
                    assertThat(min.signum()).as("%s among %d", total, size).isNotNegative();
                    assertThat(max.subtract(min)).as("%s among %d", total, size).isLessThanOrEqualTo(bd("0.01"));
                }
            }
        }

        @Test
        void amountsAlwaysHaveTwoDecimalPlaces() {
            List<ExpenseShare> shares = splitCalculator.calculateSplit(
                    bd("10.00"), SplitType.EQUAL,
                    List.of(participant("alice"), participant("bob"), participant("carol")));

            assertThat(shares).allSatisfy(s -> assertThat(s.getAmount().scale()).isEqualTo(2));
        }
    }

    // ---------- EXACT ----------

    @Nested
    class ExactSplit {

        @Test
        void multipleParticipantsKeepRequestedAmounts() {
            List<ExpenseShare> shares = splitCalculator.calculateSplit(
                    bd("120.00"), SplitType.EXACT,
                    List.of(
                            exact("alice", "50.00"),
                            exact("bob", "45.25"),
                            exact("carol", "24.75")));

            assertThat(shares)
                    .extracting(ExpenseShare::getUserId, ExpenseShare::getAmount, ExpenseShare::getPercentage)
                    .containsExactly(
                            tuple("alice", bd("50.00"), null),
                            tuple("bob", bd("45.25"), null),
                            tuple("carol", bd("24.75"), null));
            assertThat(sum(shares)).isEqualByComparingTo("120.00");
        }

        @Test
        void zeroAmountShareIsAllowed() {
            List<ExpenseShare> shares = splitCalculator.calculateSplit(
                    bd("30.00"), SplitType.EXACT,
                    List.of(exact("alice", "30.00"), exact("bob", "0.00")));

            assertThat(shares)
                    .extracting(ExpenseShare::getUserId, ExpenseShare::getAmount)
                    .containsExactly(
                            tuple("alice", bd("30.00")),
                            tuple("bob", bd("0.00")));
        }
    }

    // ---------- PERCENTAGE ----------

    @Nested
    class PercentageSplit {

        @Test
        void multipleParticipantsWithWholePercentages() {
            List<ExpenseShare> shares = splitCalculator.calculateSplit(
                    bd("200.00"), SplitType.PERCENTAGE,
                    List.of(
                            percent("alice", "50"),
                            percent("bob", "30"),
                            percent("carol", "20")));

            assertThat(shares)
                    .extracting(ExpenseShare::getUserId, ExpenseShare::getAmount, ExpenseShare::getPercentage)
                    .containsExactly(
                            tuple("alice", bd("100.00"), bd("50")),
                            tuple("bob", bd("60.00"), bd("30")),
                            tuple("carol", bd("40.00"), bd("20")));
            assertThat(sum(shares)).isEqualByComparingTo("200.00");
        }

        @Test
        void decimalPercentagesWithRounding() {
            // 125.50 x 12.5% = 15.6875 -> 15.69 ; 125.50 x 37.5% = 47.0625 -> 47.06
            // last gets 125.50 - 62.75 = 62.75
            List<ExpenseShare> shares = splitCalculator.calculateSplit(
                    bd("125.50"), SplitType.PERCENTAGE,
                    List.of(
                            percent("alice", "12.5"),
                            percent("bob", "37.5"),
                            percent("carol", "50")));

            assertThat(shares)
                    .extracting(ExpenseShare::getUserId, ExpenseShare::getAmount, ExpenseShare::getPercentage)
                    .containsExactly(
                            tuple("alice", bd("15.69"), bd("12.5")),
                            tuple("bob", bd("47.06"), bd("37.5")),
                            tuple("carol", bd("62.75"), bd("50")));
            assertThat(sum(shares)).isEqualByComparingTo("125.50");
        }

        @Test
        void twoDecimalPercentagesOnDecimalAmount() {
            // 99.99 x 33.33% = 33.326667 -> 33.33 (twice); last gets 99.99 - 66.66 = 33.33
            List<ExpenseShare> shares = splitCalculator.calculateSplit(
                    bd("99.99"), SplitType.PERCENTAGE,
                    List.of(
                            percent("alice", "33.33"),
                            percent("bob", "33.33"),
                            percent("carol", "33.34")));

            assertThat(shares)
                    .extracting(ExpenseShare::getUserId, ExpenseShare::getAmount, ExpenseShare::getPercentage)
                    .containsExactly(
                            tuple("alice", bd("33.33"), bd("33.33")),
                            tuple("bob", bd("33.33"), bd("33.33")),
                            tuple("carol", bd("33.33"), bd("33.34")));
            assertThat(sum(shares)).isEqualByComparingTo("99.99");
        }
    }

    @Nested
    class PercentageSplitBoundaries {

        @Test
        void tinyTotalAtTenPercentEachNeverGivesANegativeShare() {
            List<ExpenseShareRequest> requests = new ArrayList<>();
            for (int i = 1; i <= 10; i++) {
                requests.add(percent("user-" + i, "10"));
            }

            List<ExpenseShare> shares = splitCalculator.calculateSplit(bd("0.05"), SplitType.PERCENTAGE, requests);

            assertThat(shares).allSatisfy(share -> assertThat(share.getAmount().signum()).isNotNegative());
            assertThat(shares).allSatisfy(share -> assertThat(share.getAmount()).isLessThanOrEqualTo(bd("0.01")));
            assertThat(sum(shares)).isEqualByComparingTo("0.05");
        }

        @Test
        void leftoverCentGoesToTheShareThatLostMostInRounding() {
            // 1.00 at 33.33 / 33.34 / 33.33: exact 0.3333, 0.3334, 0.3333 -> 0.33 each, the
            // one cent left goes to the 33.34% share
            List<ExpenseShare> shares = splitCalculator.calculateSplit(
                    bd("1.00"), SplitType.PERCENTAGE,
                    List.of(percent("alice", "33.33"), percent("bob", "33.34"), percent("carol", "33.33")));

            assertThat(shares)
                    .extracting(ExpenseShare::getAmount)
                    .containsExactly(bd("0.33"), bd("0.34"), bd("0.33"));
        }

        @Test
        void zeroPercentShareGetsNothing() {
            List<ExpenseShare> shares = splitCalculator.calculateSplit(
                    bd("0.03"), SplitType.PERCENTAGE,
                    List.of(percent("alice", "50"), percent("bob", "50"), percent("carol", "0")));

            assertThat(shares.get(2).getAmount()).isEqualByComparingTo("0.00");
            assertThat(sum(shares)).isEqualByComparingTo("0.03");
            assertThat(shares).allSatisfy(share -> assertThat(share.getAmount().signum()).isNotNegative());
        }
    }

    // ---------- common properties ----------

    @Nested
    class ReturnedShares {

        @Test
        void userIdsMatchRequestOrderForEverySplitType() {
            List<String> expectedIds = List.of("u-3", "u-1", "u-2");

            List<ExpenseShare> equal = splitCalculator.calculateSplit(
                    bd("30.00"), SplitType.EQUAL,
                    List.of(participant("u-3"), participant("u-1"), participant("u-2")));
            List<ExpenseShare> exactShares = splitCalculator.calculateSplit(
                    bd("30.00"), SplitType.EXACT,
                    List.of(exact("u-3", "10.00"), exact("u-1", "10.00"), exact("u-2", "10.00")));
            List<ExpenseShare> percentage = splitCalculator.calculateSplit(
                    bd("30.00"), SplitType.PERCENTAGE,
                    List.of(percent("u-3", "40"), percent("u-1", "30"), percent("u-2", "30")));

            assertThat(equal).extracting(ExpenseShare::getUserId).containsExactlyElementsOf(expectedIds);
            assertThat(exactShares).extracting(ExpenseShare::getUserId).containsExactlyElementsOf(expectedIds);
            assertThat(percentage).extracting(ExpenseShare::getUserId).containsExactlyElementsOf(expectedIds);
        }

        @Test
        void percentageIsOnlySetForPercentageSplits() {
            List<ExpenseShare> equal = splitCalculator.calculateSplit(
                    bd("20.00"), SplitType.EQUAL,
                    List.of(participant("alice"), participant("bob")));
            // Percentage supplied on an EXACT request is ignored.
            List<ExpenseShare> exactShares = splitCalculator.calculateSplit(
                    bd("20.00"), SplitType.EXACT,
                    List.of(share("alice", "5.00", "25"), share("bob", "15.00", "75")));

            assertThat(equal).extracting(ExpenseShare::getPercentage).containsOnlyNulls();
            assertThat(exactShares).extracting(ExpenseShare::getPercentage).containsOnlyNulls();
        }

        @Test
        void sharesAreNewUnpersistedAndNotYetLinkedToAnExpense() {
            // calculateSplit has no Expense parameter, so it cannot link a parent;
            // ExpenseService sets share.expense after calling it.
            List<ExpenseShare> shares = splitCalculator.calculateSplit(
                    bd("40.00"), SplitType.EQUAL,
                    List.of(participant("alice"), participant("bob")));

            assertThat(shares).allSatisfy(s -> {
                assertThat(s.getExpense()).isNull();
                assertThat(s.getId()).isNull();
            });
        }

        @Test
        void returnsOneShareObjectPerParticipant() {
            List<ExpenseShare> shares = splitCalculator.calculateSplit(
                    bd("40.00"), SplitType.EQUAL,
                    List.of(participant("alice"), participant("bob"), participant("carol"), participant("dave")));

            assertThat(shares).hasSize(4).doesNotHaveDuplicates();
        }
    }
}
