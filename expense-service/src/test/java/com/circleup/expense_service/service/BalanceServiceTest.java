package com.circleup.expense_service.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.circleup.expense_service.dto.BalanceResponse;
import com.circleup.expense_service.dto.DebtResponse;
import com.circleup.expense_service.dto.ExpenseShareRequest;
import com.circleup.expense_service.enums.SettlementStatus;
import com.circleup.expense_service.enums.SplitType;
import com.circleup.expense_service.model.Expense;
import com.circleup.expense_service.model.ExpenseShare;
import com.circleup.expense_service.model.Settlement;
import com.circleup.expense_service.repository.ExpenseRepository;
import com.circleup.expense_service.repository.SettlementRepository;

@ExtendWith(MockitoExtension.class)
class BalanceServiceTest {

    private static final String GROUP_A = "group-a";
    private static final String GROUP_B = "group-b";

    @Mock
    private ExpenseRepository expenseRepository;

    @Mock
    private SettlementRepository settlementRepository;

    // Real collaborators: pure logic, no I/O.
    private final SplitCalculator splitCalculator = new SplitCalculator();
    private final DebtSimplifier debtSimplifier = new DebtSimplifier();

    private BalanceService balanceService;

    @BeforeEach
    void setUp() {
        balanceService = new BalanceService(
                expenseRepository, debtSimplifier, settlementRepository);
    }

    // ---------- helpers ----------

    private static BigDecimal bd(String value) {
        return new BigDecimal(value);
    }

    private static ExpenseShareRequest share(String userId, String amount, String percentage) {
        ExpenseShareRequest request = new ExpenseShareRequest();
        request.setUserId(userId);
        request.setAmount(amount == null ? null : bd(amount));
        request.setPercentage(percentage == null ? null : bd(percentage));
        return request;
    }

    /** Builds an Expense entity with shares produced by the real SplitCalculator. */
    private Expense expense(
            String groupId, String paidBy, String amount,
            SplitType splitType, List<ExpenseShareRequest> shareRequests) {

        Expense expense = new Expense();
        expense.setExpenseId(UUID.randomUUID().toString());
        expense.setGroupId(groupId);
        expense.setDescription(splitType + " expense");
        expense.setAmount(bd(amount));
        expense.setPaidBy(paidBy);
        expense.setSplitType(splitType);
        expense.setCreatedAt(LocalDateTime.now());

        List<ExpenseShare> shares = new ArrayList<>(
                splitCalculator.calculateSplit(bd(amount), splitType, shareRequests));
        shares.forEach(s -> s.setExpense(expense));
        expense.setShares(shares);

        return expense;
    }

    private static Settlement settlement(
            String groupId, String paidBy, String paidTo,
            String amount, SettlementStatus status) {

        Settlement settlement = new Settlement();
        settlement.setSettlementId(UUID.randomUUID().toString());
        settlement.setGroupId(groupId);
        settlement.setPaidBy(paidBy);
        settlement.setPaidTo(paidTo);
        settlement.setAmount(bd(amount));
        settlement.setStatus(status);
        settlement.setCreatedAt(LocalDateTime.now());
        return settlement;
    }

    /**
     * Group A fixture (alice, bob, carol):
     *  - EQUAL      90.00 paid by alice, split 3 ways        -> 30.00 each
     *  - EXACT      50.00 paid by bob: alice 10, bob 15, carol 25
     *  - PERCENTAGE 200.00 paid by carol: alice 50%, bob 30%, carol 20%
     *
     * Net (paid - owed):
     *  alice: 90  - (30 + 10 + 100) = -50.00
     *  bob:   50  - (30 + 15 +  60) = -55.00
     *  carol: 200 - (30 + 25 +  40) = 105.00
     */
    private List<Expense> groupAExpenses() {
        return List.of(
                expense(GROUP_A, "alice", "90.00", SplitType.EQUAL, List.of(
                        share("alice", null, null),
                        share("bob", null, null),
                        share("carol", null, null))),
                expense(GROUP_A, "bob", "50.00", SplitType.EXACT, List.of(
                        share("alice", "10.00", null),
                        share("bob", "15.00", null),
                        share("carol", "25.00", null))),
                expense(GROUP_A, "carol", "200.00", SplitType.PERCENTAGE, List.of(
                        share("alice", null, "50"),
                        share("bob", null, "30"),
                        share("carol", null, "20"))));
    }

    private static BigDecimal total(Map<String, BigDecimal> balances) {
        return balances.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    // ---------- calculateBalances ----------

    @Nested
    class CalculateBalances {

        @Test
        void multipleExpensesWithEqualExactAndPercentageSplits() {
            when(expenseRepository.findByGroupId(GROUP_A)).thenReturn(groupAExpenses());
            when(settlementRepository.findByGroupId(GROUP_A)).thenReturn(List.of());

            Map<String, BigDecimal> balances = balanceService.calculateBalances(GROUP_A);

            assertThat(balances).hasSize(3);
            assertThat(balances.get("alice")).isEqualByComparingTo("-50.00");
            assertThat(balances.get("bob")).isEqualByComparingTo("-55.00");
            assertThat(balances.get("carol")).isEqualByComparingTo("105.00");
            assertThat(total(balances)).isEqualByComparingTo(BigDecimal.ZERO);
        }

        @Test
        void equalSplitWithRoundingStillBalancesToZero() {
            when(expenseRepository.findByGroupId(GROUP_A)).thenReturn(List.of(
                    expense(GROUP_A, "alice", "100.00", SplitType.EQUAL, List.of(
                            share("alice", null, null),
                            share("bob", null, null),
                            share("carol", null, null)))));
            when(settlementRepository.findByGroupId(GROUP_A)).thenReturn(List.of());

            Map<String, BigDecimal> balances = balanceService.calculateBalances(GROUP_A);

            // 33.33 / 33.33 / 33.34 (remainder to last participant)
            assertThat(balances.get("alice")).isEqualByComparingTo("66.67");
            assertThat(balances.get("bob")).isEqualByComparingTo("-33.33");
            assertThat(balances.get("carol")).isEqualByComparingTo("-33.34");
            assertThat(total(balances)).isEqualByComparingTo(BigDecimal.ZERO);
        }

        @Test
        void completedSettlementsAreApplied() {
            when(expenseRepository.findByGroupId(GROUP_A)).thenReturn(groupAExpenses());
            when(settlementRepository.findByGroupId(GROUP_A)).thenReturn(List.of(
                    settlement(GROUP_A, "alice", "carol", "50.00", SettlementStatus.COMPLETED),
                    settlement(GROUP_A, "bob", "carol", "20.00", SettlementStatus.COMPLETED)));

            Map<String, BigDecimal> balances = balanceService.calculateBalances(GROUP_A);

            assertThat(balances.get("alice")).isEqualByComparingTo("0.00");
            assertThat(balances.get("bob")).isEqualByComparingTo("-35.00");
            assertThat(balances.get("carol")).isEqualByComparingTo("35.00");
            assertThat(total(balances)).isEqualByComparingTo(BigDecimal.ZERO);
        }

        @Test
        void pendingAndCancelledSettlementsDoNotAffectBalances() {
            when(expenseRepository.findByGroupId(GROUP_A)).thenReturn(groupAExpenses());
            when(settlementRepository.findByGroupId(GROUP_A)).thenReturn(List.of(
                    settlement(GROUP_A, "alice", "carol", "50.00", SettlementStatus.PENDING),
                    settlement(GROUP_A, "bob", "carol", "55.00", SettlementStatus.CANCELLED)));

            Map<String, BigDecimal> balances = balanceService.calculateBalances(GROUP_A);

            assertThat(balances.get("alice")).isEqualByComparingTo("-50.00");
            assertThat(balances.get("bob")).isEqualByComparingTo("-55.00");
            assertThat(balances.get("carol")).isEqualByComparingTo("105.00");
        }

        // SETTLED is what the receiver's confirmation sets; COMPLETED is the legacy value for the same thing
        @ParameterizedTest
        @EnumSource(value = SettlementStatus.class, names = {"SETTLED", "COMPLETED"})
        void settledAndLegacyCompletedSettlementsAreApplied(SettlementStatus settled) {
            when(expenseRepository.findByGroupId(GROUP_A)).thenReturn(groupAExpenses());
            when(settlementRepository.findByGroupId(GROUP_A)).thenReturn(List.of(
                    settlement(GROUP_A, "alice", "carol", "50.00", settled),
                    settlement(GROUP_A, "bob", "carol", "20.00", settled)));

            Map<String, BigDecimal> balances = balanceService.calculateBalances(GROUP_A);

            assertThat(balances.get("alice")).isEqualByComparingTo("0.00");
            assertThat(balances.get("bob")).isEqualByComparingTo("-35.00");
            assertThat(balances.get("carol")).isEqualByComparingTo("35.00");
            assertThat(total(balances)).isEqualByComparingTo(BigDecimal.ZERO);
        }

        // A payment claimed by the payer but not yet confirmed by the receiver does not count
        @ParameterizedTest
        @EnumSource(value = SettlementStatus.class, names = {"PENDING", "CLAIMED", "CANCELLED"})
        void settlementsNotYetSettledDoNotAffectBalances(SettlementStatus notSettled) {
            when(expenseRepository.findByGroupId(GROUP_A)).thenReturn(groupAExpenses());
            when(settlementRepository.findByGroupId(GROUP_A)).thenReturn(List.of(
                    settlement(GROUP_A, "alice", "carol", "50.00", notSettled),
                    settlement(GROUP_A, "bob", "carol", "55.00", notSettled)));

            Map<String, BigDecimal> balances = balanceService.calculateBalances(GROUP_A);

            assertThat(balances.get("alice")).isEqualByComparingTo("-50.00");
            assertThat(balances.get("bob")).isEqualByComparingTo("-55.00");
            assertThat(balances.get("carol")).isEqualByComparingTo("105.00");
        }

        @Test
        void mixOfSettledAndClaimedSettlementsOnlyAppliesSettled() {
            when(expenseRepository.findByGroupId(GROUP_A)).thenReturn(groupAExpenses());
            when(settlementRepository.findByGroupId(GROUP_A)).thenReturn(List.of(
                    settlement(GROUP_A, "alice", "carol", "50.00", SettlementStatus.SETTLED),
                    settlement(GROUP_A, "bob", "carol", "55.00", SettlementStatus.CLAIMED)));

            Map<String, BigDecimal> balances = balanceService.calculateBalances(GROUP_A);

            assertThat(balances.get("alice")).isEqualByComparingTo("0.00");
            assertThat(balances.get("bob")).isEqualByComparingTo("-55.00");
            assertThat(balances.get("carol")).isEqualByComparingTo("55.00");
        }

        @Test
        void mixOfCompletedAndPendingSettlementsOnlyAppliesCompleted() {
            when(expenseRepository.findByGroupId(GROUP_A)).thenReturn(groupAExpenses());
            when(settlementRepository.findByGroupId(GROUP_A)).thenReturn(List.of(
                    settlement(GROUP_A, "alice", "carol", "50.00", SettlementStatus.COMPLETED),
                    settlement(GROUP_A, "bob", "carol", "55.00", SettlementStatus.PENDING)));

            Map<String, BigDecimal> balances = balanceService.calculateBalances(GROUP_A);

            assertThat(balances.get("alice")).isEqualByComparingTo("0.00");
            assertThat(balances.get("bob")).isEqualByComparingTo("-55.00");
            assertThat(balances.get("carol")).isEqualByComparingTo("55.00");
        }

        @Test
        void balancesAreCalculatedIndependentlyPerGroup() {
            when(expenseRepository.findByGroupId(GROUP_A)).thenReturn(groupAExpenses());
            when(settlementRepository.findByGroupId(GROUP_A)).thenReturn(List.of(
                    settlement(GROUP_A, "alice", "carol", "50.00", SettlementStatus.COMPLETED)));

            // Group B shares user "alice" with group A but has its own data.
            when(expenseRepository.findByGroupId(GROUP_B)).thenReturn(List.of(
                    expense(GROUP_B, "alice", "40.00", SplitType.EQUAL, List.of(
                            share("alice", null, null),
                            share("dave", null, null)))));
            when(settlementRepository.findByGroupId(GROUP_B)).thenReturn(List.of());

            Map<String, BigDecimal> balancesA = balanceService.calculateBalances(GROUP_A);
            Map<String, BigDecimal> balancesB = balanceService.calculateBalances(GROUP_B);

            assertThat(balancesA).containsOnlyKeys("alice", "bob", "carol");
            assertThat(balancesA.get("alice")).isEqualByComparingTo("0.00");

            assertThat(balancesB).containsOnlyKeys("alice", "dave");
            assertThat(balancesB.get("alice")).isEqualByComparingTo("20.00");
            assertThat(balancesB.get("dave")).isEqualByComparingTo("-20.00");

            verify(expenseRepository).findByGroupId(GROUP_A);
            verify(expenseRepository).findByGroupId(GROUP_B);
            verify(settlementRepository).findByGroupId(GROUP_A);
            verify(settlementRepository).findByGroupId(GROUP_B);
        }

        @Test
        void groupWithNoExpensesOrSettlementsHasNoBalances() {
            when(expenseRepository.findByGroupId(GROUP_A)).thenReturn(List.of());
            when(settlementRepository.findByGroupId(GROUP_A)).thenReturn(List.of());

            assertThat(balanceService.calculateBalances(GROUP_A)).isEmpty();
        }
    }

    // ---------- getSimplifiedDebts ----------

    @Nested
    class GetSimplifiedDebts {

        @Test
        void simplifiedDebtsSettleAllGroupBalances() {
            when(expenseRepository.findByGroupId(GROUP_A)).thenReturn(groupAExpenses());
            when(settlementRepository.findByGroupId(GROUP_A)).thenReturn(List.of());

            List<DebtResponse> debts = balanceService.getSimplifiedDebts(GROUP_A);

            assertThat(debts).hasSize(2);
            assertThat(debts).allMatch(d -> d.getGroupId().equals(GROUP_A));
            assertThat(debts).allMatch(d -> d.getCreditorId().equals("carol"));

            BigDecimal aliceOwes = debts.stream()
                    .filter(d -> d.getDebtorId().equals("alice"))
                    .map(DebtResponse::getAmount)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal bobOwes = debts.stream()
                    .filter(d -> d.getDebtorId().equals("bob"))
                    .map(DebtResponse::getAmount)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);

            assertThat(aliceOwes).isEqualByComparingTo("50.00");
            assertThat(bobOwes).isEqualByComparingTo("55.00");
        }

        @Test
        void fullySettledGroupHasNoDebts() {
            when(expenseRepository.findByGroupId(GROUP_A)).thenReturn(groupAExpenses());
            when(settlementRepository.findByGroupId(GROUP_A)).thenReturn(List.of(
                    settlement(GROUP_A, "alice", "carol", "50.00", SettlementStatus.COMPLETED),
                    settlement(GROUP_A, "bob", "carol", "55.00", SettlementStatus.COMPLETED)));

            assertThat(balanceService.getSimplifiedDebts(GROUP_A)).isEmpty();
        }

        @Test
        void groupSettledThroughConfirmedPaymentsHasNoDebts() {
            when(expenseRepository.findByGroupId(GROUP_A)).thenReturn(groupAExpenses());
            when(settlementRepository.findByGroupId(GROUP_A)).thenReturn(List.of(
                    settlement(GROUP_A, "alice", "carol", "50.00", SettlementStatus.SETTLED),
                    settlement(GROUP_A, "bob", "carol", "55.00", SettlementStatus.SETTLED)));

            assertThat(balanceService.getSimplifiedDebts(GROUP_A)).isEmpty();
        }

        @ParameterizedTest
        @EnumSource(value = SettlementStatus.class, names = {"CLAIMED", "CANCELLED"})
        void claimedOrCancelledSettlementsStillLeaveDebtsOutstanding(SettlementStatus notSettled) {
            when(expenseRepository.findByGroupId(GROUP_A)).thenReturn(groupAExpenses());
            when(settlementRepository.findByGroupId(GROUP_A)).thenReturn(List.of(
                    settlement(GROUP_A, "alice", "carol", "50.00", notSettled),
                    settlement(GROUP_A, "bob", "carol", "55.00", notSettled)));

            List<DebtResponse> debts = balanceService.getSimplifiedDebts(GROUP_A);

            assertThat(debts).hasSize(2);
            assertThat(debts.stream().map(DebtResponse::getAmount)
                    .reduce(BigDecimal.ZERO, BigDecimal::add))
                    .isEqualByComparingTo("105.00");
        }

        @Test
        void pendingSettlementsStillLeaveDebtsOutstanding() {
            when(expenseRepository.findByGroupId(GROUP_A)).thenReturn(groupAExpenses());
            when(settlementRepository.findByGroupId(GROUP_A)).thenReturn(List.of(
                    settlement(GROUP_A, "alice", "carol", "50.00", SettlementStatus.PENDING),
                    settlement(GROUP_A, "bob", "carol", "55.00", SettlementStatus.PENDING)));

            List<DebtResponse> debts = balanceService.getSimplifiedDebts(GROUP_A);

            assertThat(debts).hasSize(2);
            assertThat(debts.stream().map(DebtResponse::getAmount)
                    .reduce(BigDecimal.ZERO, BigDecimal::add))
                    .isEqualByComparingTo("105.00");
        }
    }

    // ---------- getMemberBalances ----------

    @Nested
    class GetMemberBalances {

        @Test
        void eachMembersTotalsAndNetBalanceOrderedByUserId() {
            when(expenseRepository.findByGroupId(GROUP_A)).thenReturn(groupAExpenses());
            when(settlementRepository.findByGroupId(GROUP_A)).thenReturn(List.of());

            List<BalanceResponse> balances = balanceService.getMemberBalances(GROUP_A);

            // paid / owed / net, see the group A fixture
            assertThat(balances)
                    .extracting(BalanceResponse::getUserId, BalanceResponse::getGroupId)
                    .containsExactly(tuple("alice", GROUP_A), tuple("bob", GROUP_A), tuple("carol", GROUP_A));
            assertBalance(balances.get(0), "90.00", "140.00", "-50.00");
            assertBalance(balances.get(1), "50.00", "105.00", "-55.00");
            assertBalance(balances.get(2), "200.00", "95.00", "105.00");
            assertThat(netTotal(balances)).isEqualByComparingTo(BigDecimal.ZERO);
        }

        @Test
        void onlyCompletedPaymentsCount() {
            when(expenseRepository.findByGroupId(GROUP_A)).thenReturn(groupAExpenses());
            when(settlementRepository.findByGroupId(GROUP_A)).thenReturn(List.of(
                    settlement(GROUP_A, "alice", "carol", "50.00", SettlementStatus.COMPLETED),
                    settlement(GROUP_A, "bob", "carol", "55.00", SettlementStatus.PENDING),
                    settlement(GROUP_A, "bob", "carol", "55.00", SettlementStatus.CANCELLED)));

            List<BalanceResponse> balances = balanceService.getMemberBalances(GROUP_A);

            // alice's payment counts as paid by alice and as received (owed) by carol
            assertBalance(balances.get(0), "140.00", "140.00", "0.00");
            assertBalance(balances.get(1), "50.00", "105.00", "-55.00");
            assertBalance(balances.get(2), "200.00", "145.00", "55.00");
            assertThat(netTotal(balances)).isEqualByComparingTo(BigDecimal.ZERO);
        }

        @Test
        void netBalancesAreTheSameAsTheOnesUsedForDebts() {
            when(expenseRepository.findByGroupId(GROUP_A)).thenReturn(groupAExpenses());
            when(settlementRepository.findByGroupId(GROUP_A)).thenReturn(List.of(
                    settlement(GROUP_A, "bob", "carol", "20.00", SettlementStatus.COMPLETED)));

            List<BalanceResponse> balances = balanceService.getMemberBalances(GROUP_A);
            Map<String, BigDecimal> net = balanceService.calculateBalances(GROUP_A);

            assertThat(balances).hasSize(net.size());
            assertThat(balances).allSatisfy(balance ->
                    assertThat(balance.getNetBalance()).isEqualByComparingTo(net.get(balance.getUserId())));
        }

        @Test
        void unevenEqualSplitBalancesToTheCent() {
            when(expenseRepository.findByGroupId(GROUP_A)).thenReturn(List.of(
                    expense(GROUP_A, "alice", "100.00", SplitType.EQUAL, List.of(
                            share("alice", null, null),
                            share("bob", null, null),
                            share("carol", null, null)))));
            when(settlementRepository.findByGroupId(GROUP_A)).thenReturn(List.of());

            List<BalanceResponse> balances = balanceService.getMemberBalances(GROUP_A);

            assertBalance(balances.get(0), "100.00", "33.33", "66.67");
            assertBalance(balances.get(1), "0", "33.33", "-33.33");
            assertBalance(balances.get(2), "0", "33.34", "-33.34");
            assertThat(netTotal(balances)).isEqualByComparingTo(BigDecimal.ZERO);
        }

        @Test
        void groupWithNoExpensesOrSettlementsHasNoBalances() {
            when(expenseRepository.findByGroupId(GROUP_A)).thenReturn(List.of());
            when(settlementRepository.findByGroupId(GROUP_A)).thenReturn(List.of());

            assertThat(balanceService.getMemberBalances(GROUP_A)).isEmpty();
        }

        private static void assertBalance(BalanceResponse balance, String paid, String owed, String net) {
            assertThat(balance.getTotalPaid()).isEqualByComparingTo(paid);
            assertThat(balance.getTotalOwed()).isEqualByComparingTo(owed);
            assertThat(balance.getNetBalance()).isEqualByComparingTo(net);
        }

        private static BigDecimal netTotal(List<BalanceResponse> balances) {
            return balances.stream().map(BalanceResponse::getNetBalance).reduce(BigDecimal.ZERO, BigDecimal::add);
        }
    }

    // ---------- validation ----------

    @Nested
    class Validation {

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"   ", "\t"})
        void calculateBalancesRejectsInvalidGroupId(String groupId) {
            assertThatThrownBy(() -> balanceService.calculateBalances(groupId))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Group ID is required");

            verify(expenseRepository, never()).findByGroupId(anyString());
            verify(settlementRepository, never()).findByGroupId(anyString());
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"   "})
        void getSimplifiedDebtsRejectsInvalidGroupId(String groupId) {
            assertThatThrownBy(() -> balanceService.getSimplifiedDebts(groupId))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Group ID is required");

            verify(expenseRepository, never()).findByGroupId(anyString());
        }

        @ParameterizedTest
        @NullAndEmptySource
        @ValueSource(strings = {"   "})
        void getMemberBalancesRejectsInvalidGroupId(String groupId) {
            assertThatThrownBy(() -> balanceService.getMemberBalances(groupId))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Group ID is required");

            verify(expenseRepository, never()).findByGroupId(anyString());
        }
    }
}
