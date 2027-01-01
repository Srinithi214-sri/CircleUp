package com.circleup.expense_service.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import com.circleup.expense_service.dto.SettlementRequest;
import com.circleup.expense_service.dto.SettlementResponse;
import com.circleup.expense_service.enums.SettlementStatus;
import com.circleup.expense_service.exception.IdempotencyKeyReusedException;
import com.circleup.expense_service.exception.SettlementNotFoundException;
import com.circleup.expense_service.exception.SettlementStateConflictException;
import com.circleup.expense_service.model.Settlement;
import com.circleup.expense_service.repository.SettlementRepository;

@ExtendWith(MockitoExtension.class)
class SettlementServiceTest {

    private static final String GROUP_ID = "group-1";
    private static final String SETTLEMENT_ID = "settlement-1";
    private static final String UUID_PATTERN =
            "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";

    @Mock
    private SettlementRepository settlementRepository;

    private SettlementService settlementService;

    @BeforeEach
    void setUp() {
        settlementService = new SettlementService(settlementRepository);
    }

    // ---------- helpers ----------

    private static BigDecimal bd(String value) {
        return new BigDecimal(value);
    }

    private static SettlementRequest request(String paidBy, String paidTo, String amount) {
        SettlementRequest request = new SettlementRequest();
        request.setGroupId(GROUP_ID);
        request.setPaidBy(paidBy);
        request.setPaidTo(paidTo);
        request.setAmount(bd(amount));
        return request;
    }

    /** A persisted settlement as the repository would return it. */
    private static Settlement stored(
            String settlementId, String paidBy, String paidTo, String amount,
            SettlementStatus status, LocalDateTime createdAt) {

        Settlement settlement = new Settlement();
        settlement.setSettlementId(settlementId);
        settlement.setGroupId(GROUP_ID);
        settlement.setPaidBy(paidBy);
        settlement.setPaidTo(paidTo);
        settlement.setAmount(bd(amount));
        settlement.setStatus(status);
        settlement.setCreatedAt(createdAt);
        return settlement;
    }

    private Settlement captureSaved() {
        ArgumentCaptor<Settlement> captor = ArgumentCaptor.forClass(Settlement.class);
        verify(settlementRepository).save(captor.capture());
        return captor.getValue();
    }

    private static void assertResponseMatches(SettlementResponse response, Settlement entity) {
        assertThat(response.getSettlementId()).isEqualTo(entity.getSettlementId());
        assertThat(response.getGroupId()).isEqualTo(entity.getGroupId());
        assertThat(response.getPaidBy()).isEqualTo(entity.getPaidBy());
        assertThat(response.getPaidTo()).isEqualTo(entity.getPaidTo());
        assertThat(response.getAmount()).isEqualByComparingTo(entity.getAmount());
        assertThat(response.getStatus()).isEqualTo(entity.getStatus());
        assertThat(response.getCreatedAt()).isEqualTo(entity.getCreatedAt());
    }

    // ---------- record with an Idempotency-Key ----------

    @Nested
    class RecordWithIdempotencyKey {

        @Test
        void theFirstRequestSavesThePaymentWithItsKey() {
            when(settlementRepository.findByGroupIdAndIdempotencyKey(GROUP_ID, "key-1")).thenReturn(Optional.empty());

            RecordedSettlement recorded = settlementService.recordSettlement(request("bob", "alice", "45.50"), "key-1");

            ArgumentCaptor<Settlement> captor = ArgumentCaptor.forClass(Settlement.class);
            verify(settlementRepository).saveAndFlush(captor.capture());
            assertThat(captor.getValue().getIdempotencyKey()).isEqualTo("key-1");
            assertThat(recorded.replayed()).isFalse();
            assertResponseMatches(recorded.settlement(), captor.getValue());
        }

        @Test
        void aRetryWithTheSameKeyGetsTheEarlierPaymentAndSavesNothing() {
            Settlement earlier = stored(SETTLEMENT_ID, "bob", "alice", "45.50",
                    SettlementStatus.PENDING, LocalDateTime.of(2026, 12, 25, 9, 0));
            when(settlementRepository.findByGroupIdAndIdempotencyKey(GROUP_ID, "key-1")).thenReturn(Optional.of(earlier));

            // 45.5 and 45.50 are the same amount
            RecordedSettlement recorded = settlementService.recordSettlement(request("bob", "alice", "45.5"), "key-1");

            assertThat(recorded.replayed()).isTrue();
            assertResponseMatches(recorded.settlement(), earlier);
            verify(settlementRepository, never()).save(any());
            verify(settlementRepository, never()).saveAndFlush(any());
        }

        @Test
        void theSameKeyForADifferentPaymentIsRefused() {
            Settlement earlier = stored(SETTLEMENT_ID, "bob", "alice", "10.00",
                    SettlementStatus.PENDING, LocalDateTime.of(2026, 12, 25, 9, 0));
            when(settlementRepository.findByGroupIdAndIdempotencyKey(GROUP_ID, "key-1")).thenReturn(Optional.of(earlier));

            assertThatThrownBy(() -> settlementService.recordSettlement(request("bob", "alice", "20.00"), "key-1"))
                    .isInstanceOf(IdempotencyKeyReusedException.class);
            assertThatThrownBy(() -> settlementService.recordSettlement(request("carol", "alice", "10.00"), "key-1"))
                    .isInstanceOf(IdempotencyKeyReusedException.class);
            verify(settlementRepository, never()).saveAndFlush(any());
        }

        @Test
        void aRetryOfACancelledAttemptIsRefusedAndSavesNothing() {
            Settlement earlier = stored(SETTLEMENT_ID, "bob", "alice", "45.50",
                    SettlementStatus.CANCELLED, LocalDateTime.of(2026, 12, 25, 9, 0));
            when(settlementRepository.findByGroupIdAndIdempotencyKey(GROUP_ID, "key-1")).thenReturn(Optional.of(earlier));

            assertThatThrownBy(() -> settlementService.recordSettlement(request("bob", "alice", "45.50"), "key-1"))
                    .isInstanceOf(SettlementStateConflictException.class)
                    .hasMessage("This payment attempt was cancelled. Start a new attempt with a new Idempotency-Key.");
            assertThat(earlier.getStatus()).isEqualTo(SettlementStatus.CANCELLED);
            verify(settlementRepository, never()).save(any());
            verify(settlementRepository, never()).saveAndFlush(any());
        }

        @Test
        void withoutAKeyEveryRequestIsANewPayment() {
            settlementService.recordSettlement(request("bob", "alice", "10.00"), null);

            verify(settlementRepository, never()).findByGroupIdAndIdempotencyKey(any(), any());
            assertThat(captureSaved().getIdempotencyKey()).isNull();
        }

        @Test
        void anInvalidPaymentIsRefusedBeforeTheKeyIsLookedUp() {
            assertThatThrownBy(() -> settlementService.recordSettlement(request("bob", "bob", "10.00"), "key-1"))
                    .isInstanceOf(IllegalArgumentException.class);
            verifyNoMoreInteractions(settlementRepository);
        }
    }

    // ---------- create ----------

    @Nested
    class CreateSettlement {

        @Test
        void createsAndSavesSettlementFromRequest() {
            SettlementResponse response =
                    settlementService.createSettlement(request("bob", "alice", "45.50"));

            Settlement saved = captureSaved();

            assertThat(saved.getGroupId()).isEqualTo(GROUP_ID);
            assertThat(saved.getPaidBy()).isEqualTo("bob");
            assertThat(saved.getPaidTo()).isEqualTo("alice");
            assertThat(saved.getAmount()).isEqualByComparingTo("45.50");

            assertResponseMatches(response, saved);
            verifyNoMoreInteractions(settlementRepository);
        }

        @Test
        void generatesUuidAndCreationTimestamp() {
            LocalDateTime before = LocalDateTime.now();

            SettlementResponse response =
                    settlementService.createSettlement(request("bob", "alice", "10.00"));

            LocalDateTime after = LocalDateTime.now();
            Settlement saved = captureSaved();

            assertThat(saved.getSettlementId()).matches(UUID_PATTERN);
            assertThat(saved.getCreatedAt()).isBetween(before, after);
            assertThat(response.getSettlementId()).isEqualTo(saved.getSettlementId());
            assertThat(response.getCreatedAt()).isEqualTo(saved.getCreatedAt());
        }

        @Test
        void generatesDistinctIdPerSettlement() {
            SettlementResponse first =
                    settlementService.createSettlement(request("bob", "alice", "10.00"));
            SettlementResponse second =
                    settlementService.createSettlement(request("bob", "alice", "10.00"));

            assertThat(first.getSettlementId()).isNotEqualTo(second.getSettlementId());
        }

        @Test
        void initialStatusIsPending() {
            SettlementResponse response =
                    settlementService.createSettlement(request("carol", "alice", "5.00"));

            assertThat(captureSaved().getStatus()).isEqualTo(SettlementStatus.PENDING);
            assertThat(response.getStatus()).isEqualTo(SettlementStatus.PENDING);
        }

        @ParameterizedTest
        @ValueSource(strings = {"10.005", "0.001", "99.999"})
        void moreThanTwoDecimalsIsRejectedWithoutSaving(String amount) {
            assertThatThrownBy(() -> settlementService.createSettlement(request("bob", "alice", amount)))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Settlement amount must have at most 2 decimal places");
            verifyNoMoreInteractions(settlementRepository);
        }

        @ParameterizedTest
        @ValueSource(strings = {"10.5", "10.500", "0.01", "7"})
        void upToTwoMeaningfulDecimalsIsAccepted(String amount) {
            settlementService.createSettlement(request("bob", "alice", amount));

            assertThat(captureSaved().getAmount()).isEqualByComparingTo(amount);
        }
    }

    // ---------- get by id ----------

    @Nested
    class GetSettlementById {

        @Test
        void returnsMappedSettlement() {
            LocalDateTime createdAt = LocalDateTime.of(2026, 12, 5, 14, 20, 30);
            Settlement entity = stored(SETTLEMENT_ID, "bob", "alice", "30.00",
                    SettlementStatus.COMPLETED, createdAt);
            when(settlementRepository.findById(SETTLEMENT_ID)).thenReturn(Optional.of(entity));

            SettlementResponse response = settlementService.getSettlementById(SETTLEMENT_ID);

            assertThat(response.getSettlementId()).isEqualTo(SETTLEMENT_ID);
            assertThat(response.getGroupId()).isEqualTo(GROUP_ID);
            assertThat(response.getPaidBy()).isEqualTo("bob");
            assertThat(response.getPaidTo()).isEqualTo("alice");
            assertThat(response.getAmount()).isEqualByComparingTo("30.00");
            assertThat(response.getStatus()).isEqualTo(SettlementStatus.COMPLETED);
            assertThat(response.getCreatedAt()).isEqualTo(createdAt);

            verify(settlementRepository).findById(SETTLEMENT_ID);
            verifyNoMoreInteractions(settlementRepository);
        }
    }

    // ---------- group history ----------

    @Nested
    class GetGroupSettlements {

        @Test
        void returnsTheRequestedPageMapped() {
            LocalDateTime t1 = LocalDateTime.of(2026, 12, 1, 9, 0);
            LocalDateTime t2 = LocalDateTime.of(2026, 12, 2, 9, 0);
            LocalDateTime t3 = LocalDateTime.of(2026, 12, 3, 9, 0);
            Pageable pageable = PageRequest.of(1, 3);
            when(settlementRepository.findByGroupId(GROUP_ID, pageable)).thenReturn(new PageImpl<>(List.of(
                    stored("s-3", "dave", "bob", "5.25", SettlementStatus.CANCELLED, t3),
                    stored("s-2", "carol", "alice", "20.00", SettlementStatus.COMPLETED, t2),
                    stored("s-1", "bob", "alice", "10.00", SettlementStatus.PENDING, t1)),
                    pageable, 7));

            Page<SettlementResponse> page = settlementService.getGroupSettlements(GROUP_ID, pageable);

            // existing CANCELLED records are still shown
            assertThat(page.getContent())
                    .extracting(SettlementResponse::getSettlementId,
                            SettlementResponse::getPaidBy,
                            SettlementResponse::getPaidTo,
                            SettlementResponse::getAmount,
                            SettlementResponse::getStatus,
                            SettlementResponse::getCreatedAt)
                    .containsExactly(
                            tuple("s-3", "dave", "bob", bd("5.25"), SettlementStatus.CANCELLED, t3),
                            tuple("s-2", "carol", "alice", bd("20.00"), SettlementStatus.COMPLETED, t2),
                            tuple("s-1", "bob", "alice", bd("10.00"), SettlementStatus.PENDING, t1));
            assertThat(page.getContent()).allMatch(r -> r.getGroupId().equals(GROUP_ID));
            assertThat(page.getTotalElements()).isEqualTo(7);
            assertThat(page.getNumber()).isEqualTo(1);

            verify(settlementRepository).findByGroupId(GROUP_ID, pageable);
            verifyNoMoreInteractions(settlementRepository);
        }

        @Test
        void groupWithoutSettlementsIsAnEmptyPage() {
            Pageable pageable = PageRequest.of(0, 10);
            when(settlementRepository.findByGroupId(GROUP_ID, pageable)).thenReturn(Page.empty(pageable));

            assertThat(settlementService.getGroupSettlements(GROUP_ID, pageable)).isEmpty();
        }
    }

    // ---------- update status ----------

    @Nested
    class ChangeStatus {

        private void storedWith(SettlementStatus status) {
            when(settlementRepository.findByIdForUpdate(SETTLEMENT_ID)).thenReturn(Optional.of(
                    stored(SETTLEMENT_ID, "bob", "alice", "40.00", status, LocalDateTime.now())));
        }

        @Test
        void pendingToClaimedIsSavedAndReturned() {
            LocalDateTime createdAt = LocalDateTime.of(2026, 12, 10, 8, 0);
            Settlement entity = stored(SETTLEMENT_ID, "bob", "alice", "40.00",
                    SettlementStatus.PENDING, createdAt);
            when(settlementRepository.findByIdForUpdate(SETTLEMENT_ID)).thenReturn(Optional.of(entity));

            StatusChange change = settlementService.changeStatus(SETTLEMENT_ID, SettlementStatus.CLAIMED);

            Settlement saved = captureSaved();

            assertThat(saved).isSameAs(entity);
            assertThat(saved.getStatus()).isEqualTo(SettlementStatus.CLAIMED);
            // Only the status changes.
            assertThat(saved.getSettlementId()).isEqualTo(SETTLEMENT_ID);
            assertThat(saved.getPaidBy()).isEqualTo("bob");
            assertThat(saved.getPaidTo()).isEqualTo("alice");
            assertThat(saved.getAmount()).isEqualByComparingTo("40.00");
            assertThat(saved.getCreatedAt()).isEqualTo(createdAt);

            assertThat(change.changed()).isTrue();
            assertResponseMatches(change.settlement(), saved);
            assertThat(change.settlement().getStatus()).isEqualTo(SettlementStatus.CLAIMED);
        }

        @Test
        void locksAndFindsBeforeSaving() {
            storedWith(SettlementStatus.PENDING);

            settlementService.changeStatus(SETTLEMENT_ID, SettlementStatus.CLAIMED);

            InOrder order = inOrder(settlementRepository);
            order.verify(settlementRepository).findByIdForUpdate(SETTLEMENT_ID);
            order.verify(settlementRepository).save(any(Settlement.class));
            verifyNoMoreInteractions(settlementRepository);
        }

        @ParameterizedTest
        @EnumSource(value = SettlementStatus.class, names = {"SETTLED", "CANCELLED"})
        void aClaimedPaymentCanBeSettledOrCancelled(SettlementStatus target) {
            storedWith(SettlementStatus.CLAIMED);

            StatusChange change = settlementService.changeStatus(SETTLEMENT_ID, target);

            assertThat(change.changed()).isTrue();
            assertThat(change.settlement().getStatus()).isEqualTo(target);
            assertThat(captureSaved().getStatus()).isEqualTo(target);
        }

        // A retried request finds the payment already where it wanted it: nothing is saved and
        // the caller is told nothing changed, so no second notification goes out
        @ParameterizedTest
        @EnumSource(value = SettlementStatus.class, names = {"CLAIMED", "SETTLED", "CANCELLED"})
        void repeatingTheSameMoveChangesNothing(SettlementStatus status) {
            storedWith(status);

            StatusChange change = settlementService.changeStatus(SETTLEMENT_ID, status);

            assertThat(change.changed()).isFalse();
            assertThat(change.settlement().getStatus()).isEqualTo(status);
            verify(settlementRepository, never()).save(any());
        }

        @Test
        void aLegacyCompletedPaymentIsAlreadySettled() {
            storedWith(SettlementStatus.COMPLETED);

            StatusChange change = settlementService.changeStatus(SETTLEMENT_ID, SettlementStatus.SETTLED);

            assertThat(change.changed()).isFalse();
            assertThat(change.settlement().getStatus()).isEqualTo(SettlementStatus.COMPLETED);
            verify(settlementRepository, never()).save(any());
        }

        @ParameterizedTest
        @CsvSource({
                "PENDING, SETTLED",
                "PENDING, CANCELLED",
                "SETTLED, CLAIMED",
                "SETTLED, CANCELLED",
                "CANCELLED, CLAIMED",
                "CANCELLED, SETTLED",
                "COMPLETED, CLAIMED",
                "COMPLETED, CANCELLED"
        })
        void aMoveTheCurrentStatusDoesNotAllowIsAConflictAndChangesNothing(
                SettlementStatus current, SettlementStatus target) {
            Settlement entity = stored(SETTLEMENT_ID, "bob", "alice", "40.00", current, LocalDateTime.now());
            when(settlementRepository.findByIdForUpdate(SETTLEMENT_ID)).thenReturn(Optional.of(entity));

            assertThatThrownBy(() -> settlementService.changeStatus(SETTLEMENT_ID, target))
                    .isInstanceOf(SettlementStateConflictException.class);
            assertThat(entity.getStatus()).isEqualTo(current);
            verify(settlementRepository, never()).save(any());
        }

        @Test
        void theConflictMessageSaysWhyTheMoveIsRefused() {
            storedWith(SettlementStatus.PENDING);

            assertThatThrownBy(() -> settlementService.changeStatus(SETTLEMENT_ID, SettlementStatus.SETTLED))
                    .isInstanceOf(SettlementStateConflictException.class)
                    .hasMessage("This payment hasn't been marked as paid yet, so it can't be confirmed as received.");
        }

        @ParameterizedTest
        @EnumSource(value = SettlementStatus.class, names = {"PENDING", "COMPLETED"})
        void onlyClaimedSettledOrCancelledCanBeSet(SettlementStatus target) {
            // no reverting to PENDING, and COMPLETED is only a legacy value
            assertThatThrownBy(() -> settlementService.changeStatus(SETTLEMENT_ID, target))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("A settlement can only be marked as CLAIMED, SETTLED or CANCELLED");
            verifyNoMoreInteractions(settlementRepository);
        }

        @Test
        void missingStatusIsRejected() {
            assertThatThrownBy(() -> settlementService.changeStatus(SETTLEMENT_ID, null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Settlement status is required");
            verifyNoMoreInteractions(settlementRepository);
        }

        @Test
        void missingSettlementIsNotFound() {
            when(settlementRepository.findByIdForUpdate(SETTLEMENT_ID)).thenReturn(Optional.empty());

            assertThatThrownBy(() -> settlementService.changeStatus(SETTLEMENT_ID, SettlementStatus.CLAIMED))
                    .isInstanceOf(SettlementNotFoundException.class);
            verify(settlementRepository, never()).save(any());
        }
    }
}
