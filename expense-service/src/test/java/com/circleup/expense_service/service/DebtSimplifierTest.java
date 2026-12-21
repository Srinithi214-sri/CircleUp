package com.circleup.expense_service.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import com.circleup.expense_service.dto.DebtResponse;

class DebtSimplifierTest {

    private static final String GROUP_ID = "group-1";

    private DebtSimplifier debtSimplifier;

    @BeforeEach
    void setUp() {
        debtSimplifier = new DebtSimplifier();
    }

    // ---------- helpers ----------

    private static BigDecimal bd(String value) {
        return new BigDecimal(value);
    }

    /** Insertion-ordered map so the greedy pairing order is deterministic. */
    private static Map<String, BigDecimal> balances(Object... userAndAmount) {
        Map<String, BigDecimal> map = new LinkedHashMap<>();
        for (int i = 0; i < userAndAmount.length; i += 2) {
            map.put((String) userAndAmount[i], bd((String) userAndAmount[i + 1]));
        }
        return map;
    }

    /** Applies every debt to a copy of the balances; all must end at zero. */
    private static void assertAllSettled(
            Map<String, BigDecimal> original, List<DebtResponse> debts) {

        Map<String, BigDecimal> remaining = new HashMap<>(original);

        for (DebtResponse debt : debts) {
            remaining.merge(debt.getDebtorId(), debt.getAmount(), BigDecimal::add);
            remaining.merge(debt.getCreditorId(), debt.getAmount().negate(), BigDecimal::add);
        }

        remaining.forEach((user, amount) ->
                assertThat(amount)
                        .as("remaining balance for %s", user)
                        .isEqualByComparingTo(BigDecimal.ZERO));
    }

    private static void assertDebt(
            DebtResponse debt, String debtor, String creditor, String amount) {

        assertThat(debt.getGroupId()).isEqualTo(GROUP_ID);
        assertThat(debt.getDebtorId()).isEqualTo(debtor);
        assertThat(debt.getCreditorId()).isEqualTo(creditor);
        assertThat(debt.getAmount()).isEqualByComparingTo(amount);
    }

    private static BigDecimal sumPositive(Map<String, BigDecimal> balances) {
        return balances.values().stream()
                .filter(v -> v.signum() > 0)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static BigDecimal sumNegativeAbs(Map<String, BigDecimal> balances) {
        return balances.values().stream()
                .filter(v -> v.signum() < 0)
                .map(BigDecimal::abs)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static BigDecimal sumDebts(List<DebtResponse> debts) {
        return debts.stream()
                .map(DebtResponse::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    // ---------- simplification scenarios ----------

    @Nested
    class Simplification {

        @Test
        void oneDebtorOneCreditor() {
            Map<String, BigDecimal> input = balances("alice", "50.00", "bob", "-50.00");

            List<DebtResponse> debts = debtSimplifier.simplifyDebts(GROUP_ID, input);

            assertThat(debts).hasSize(1);
            assertDebt(debts.get(0), "bob", "alice", "50.00");
            assertAllSettled(input, debts);
        }

        @Test
        void multipleDebtorsOneCreditor() {
            Map<String, BigDecimal> input = balances(
                    "alice", "90.00",
                    "bob", "-30.00",
                    "carol", "-40.00",
                    "dave", "-20.00");

            List<DebtResponse> debts = debtSimplifier.simplifyDebts(GROUP_ID, input);

            assertThat(debts).hasSize(3);
            assertDebt(debts.get(0), "bob", "alice", "30.00");
            assertDebt(debts.get(1), "carol", "alice", "40.00");
            assertDebt(debts.get(2), "dave", "alice", "20.00");
            assertThat(debts).allMatch(d -> d.getCreditorId().equals("alice"));
            assertAllSettled(input, debts);
        }

        @Test
        void oneDebtorMultipleCreditors() {
            Map<String, BigDecimal> input = balances(
                    "alice", "25.00",
                    "bob", "35.00",
                    "carol", "-60.00");

            List<DebtResponse> debts = debtSimplifier.simplifyDebts(GROUP_ID, input);

            assertThat(debts).hasSize(2);
            assertDebt(debts.get(0), "carol", "alice", "25.00");
            assertDebt(debts.get(1), "carol", "bob", "35.00");
            assertThat(debts).allMatch(d -> d.getDebtorId().equals("carol"));
            assertAllSettled(input, debts);
        }

        @Test
        void multipleDebtorsMultipleCreditors() {
            Map<String, BigDecimal> input = balances(
                    "alice", "70.00",
                    "bob", "-40.00",
                    "carol", "30.00",
                    "dave", "-45.00",
                    "erin", "-15.00");

            List<DebtResponse> debts = debtSimplifier.simplifyDebts(GROUP_ID, input);

            // Greedy pairing: bob->alice 40, dave->alice 30, dave->carol 15, erin->carol 15
            assertThat(debts).hasSize(4);
            assertDebt(debts.get(0), "bob", "alice", "40.00");
            assertDebt(debts.get(1), "dave", "alice", "30.00");
            assertDebt(debts.get(2), "dave", "carol", "15.00");
            assertDebt(debts.get(3), "erin", "carol", "15.00");
            // never more than (participants with non-zero balance - 1) transfers
            assertThat(debts.size()).isLessThanOrEqualTo(input.size() - 1);
            assertAllSettled(input, debts);
        }

        @Test
        void exactMatchingDebtorAndCreditorAmounts() {
            Map<String, BigDecimal> input = balances(
                    "alice", "40.00",
                    "bob", "-40.00",
                    "carol", "25.50",
                    "dave", "-25.50");

            List<DebtResponse> debts = debtSimplifier.simplifyDebts(GROUP_ID, input);

            assertThat(debts).hasSize(2);
            assertDebt(debts.get(0), "bob", "alice", "40.00");
            assertDebt(debts.get(1), "dave", "carol", "25.50");
            assertAllSettled(input, debts);
        }

        @Test
        void decimalAmountsWithTwoDecimalPlaces() {
            Map<String, BigDecimal> input = balances(
                    "alice", "33.34",
                    "bob", "-16.67",
                    "carol", "-16.67");

            List<DebtResponse> debts = debtSimplifier.simplifyDebts(GROUP_ID, input);

            assertThat(debts).hasSize(2);
            assertDebt(debts.get(0), "bob", "alice", "16.67");
            assertDebt(debts.get(1), "carol", "alice", "16.67");
            assertThat(debts).allMatch(d -> d.getAmount().scale() == 2);
            assertAllSettled(input, debts);
        }

        @Test
        void zeroBalancesAreIgnored() {
            Map<String, BigDecimal> input = balances(
                    "alice", "20.00",
                    "bob", "0.00",
                    "carol", "-20.00",
                    "dave", "0");

            List<DebtResponse> debts = debtSimplifier.simplifyDebts(GROUP_ID, input);

            assertThat(debts).hasSize(1);
            assertDebt(debts.get(0), "carol", "alice", "20.00");
            assertThat(debts)
                    .noneMatch(d -> d.getDebtorId().equals("bob")
                            || d.getCreditorId().equals("bob")
                            || d.getDebtorId().equals("dave")
                            || d.getCreditorId().equals("dave"));
        }

        @Test
        void allZeroBalancesProduceNoDebts() {
            Map<String, BigDecimal> input = balances("alice", "0.00", "bob", "0.00");

            assertThat(debtSimplifier.simplifyDebts(GROUP_ID, input)).isEmpty();
        }

        @Test
        void emptyBalanceMapProducesNoDebts() {
            assertThat(debtSimplifier.simplifyDebts(GROUP_ID, new HashMap<>())).isEmpty();
        }

        @Test
        void totalDebtorAmountsEqualTotalCreditorAmounts() {
            Map<String, BigDecimal> input = balances(
                    "alice", "120.75",
                    "bob", "-60.25",
                    "carol", "19.50",
                    "dave", "-80.00");

            List<DebtResponse> debts = debtSimplifier.simplifyDebts(GROUP_ID, input);

            BigDecimal owed = sumNegativeAbs(input);
            BigDecimal owing = sumPositive(input);

            assertThat(owed).isEqualByComparingTo(owing);
            assertThat(sumDebts(debts)).isEqualByComparingTo(owed);
            assertThat(debts).allMatch(d -> d.getAmount().signum() > 0);
            assertAllSettled(input, debts);
        }

        @Test
        void inputMapIsNotModified() {
            Map<String, BigDecimal> input = balances("alice", "10.00", "bob", "-10.00");
            Map<String, BigDecimal> snapshot = new HashMap<>(input);

            debtSimplifier.simplifyDebts(GROUP_ID, input);

            assertThat(input).isEqualTo(snapshot);
        }
    }

    // ---------- validation ----------

    @Nested
    class Validation {

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"   ", "\t"})
        void invalidGroupIdIsRejected(String groupId) {
            Map<String, BigDecimal> input = balances("alice", "10.00", "bob", "-10.00");

            assertThatThrownBy(() -> debtSimplifier.simplifyDebts(groupId, input))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Group ID is required");
        }

        @Test
        void nullBalanceMapReturnsEmptyList() {
            // Current contract: a null map is treated like an empty one.
            assertThat(debtSimplifier.simplifyDebts(GROUP_ID, null)).isEmpty();
        }

        @Test
        void nullUserIdIsRejected() {
            Map<String, BigDecimal> input = new HashMap<>();
            input.put(null, bd("10.00"));
            input.put("bob", bd("-10.00"));

            assertThatThrownBy(() -> debtSimplifier.simplifyDebts(GROUP_ID, input))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("User ID and balance cannot be null");
        }

        @Test
        void nullBalanceValueIsRejected() {
            Map<String, BigDecimal> input = new HashMap<>();
            input.put("alice", null);
            input.put("bob", bd("-10.00"));

            assertThatThrownBy(() -> debtSimplifier.simplifyDebts(GROUP_ID, input))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("User ID and balance cannot be null");
        }

        @Test
        void nonZeroTotalBalanceIsRejected() {
            Map<String, BigDecimal> input = balances("alice", "50.00", "bob", "-49.99");

            assertThatThrownBy(() -> debtSimplifier.simplifyDebts(GROUP_ID, input))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Total group balances must equal zero");
        }

        @Test
        void zeroTotalWithDifferentScalesIsAccepted() {
            Map<String, BigDecimal> input = balances("alice", "10", "bob", "-10.00");

            List<DebtResponse> debts = debtSimplifier.simplifyDebts(GROUP_ID, input);

            assertThat(debts).hasSize(1);
            assertDebt(debts.get(0), "bob", "alice", "10.00");
        }
    }
}
