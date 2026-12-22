package com.circleup.expense_service.service;

import static org.assertj.core.api.Assertions.assertThat;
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
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.circleup.expense_service.dto.SettlementRequest;
import com.circleup.expense_service.dto.SettlementResponse;
import com.circleup.expense_service.enums.SettlementStatus;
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

    // ---------- get all ----------

    @Nested
    class GetGroupSettlements {

        @Test
        void returnsTheGroupsSettlementsMappedInRepositoryOrder() {
            LocalDateTime t1 = LocalDateTime.of(2026, 12, 1, 9, 0);
            LocalDateTime t2 = LocalDateTime.of(2026, 12, 2, 9, 0);
            LocalDateTime t3 = LocalDateTime.of(2026, 12, 3, 9, 0);
            when(settlementRepository.findByGroupIdOrderByCreatedAtDesc(GROUP_ID)).thenReturn(List.of(
                    stored("s-1", "bob", "alice", "10.00", SettlementStatus.PENDING, t1),
                    stored("s-2", "carol", "alice", "20.00", SettlementStatus.COMPLETED, t2),
                    stored("s-3", "dave", "bob", "5.25", SettlementStatus.CANCELLED, t3)));

            List<SettlementResponse> responses = settlementService.getGroupSettlements(GROUP_ID);

            assertThat(responses)
                    .extracting(SettlementResponse::getSettlementId,
                            SettlementResponse::getPaidBy,
                            SettlementResponse::getPaidTo,
                            SettlementResponse::getAmount,
                            SettlementResponse::getStatus,
                            SettlementResponse::getCreatedAt)
                    .containsExactly(
                            tuple("s-1", "bob", "alice", bd("10.00"), SettlementStatus.PENDING, t1),
                            tuple("s-2", "carol", "alice", bd("20.00"), SettlementStatus.COMPLETED, t2),
                            tuple("s-3", "dave", "bob", bd("5.25"), SettlementStatus.CANCELLED, t3));
            assertThat(responses).allMatch(r -> r.getGroupId().equals(GROUP_ID));

            verify(settlementRepository).findByGroupIdOrderByCreatedAtDesc(GROUP_ID);
            verifyNoMoreInteractions(settlementRepository);
        }

        @Test
        void returnsEmptyListWhenNoSettlements() {
            when(settlementRepository.findByGroupIdOrderByCreatedAtDesc(GROUP_ID)).thenReturn(List.of());

            assertThat(settlementService.getGroupSettlements(GROUP_ID)).isEmpty();
        }
    }

    // ---------- delete a deleted group's settlements ----------

    @Test
    void deleteForGroupDeletesTheGroupsSettlements() {
        when(settlementRepository.deleteByGroupId(GROUP_ID)).thenReturn(2);

        assertThat(settlementService.deleteForGroup(GROUP_ID)).isEqualTo(2);
        verify(settlementRepository).deleteByGroupId(GROUP_ID);
    }

    // ---------- update status ----------

    @Nested
    class UpdateSettlementStatus {

        @Test
        void pendingToCompletedIsSavedAndReturned() {
            LocalDateTime createdAt = LocalDateTime.of(2026, 12, 10, 8, 0);
            Settlement entity = stored(SETTLEMENT_ID, "bob", "alice", "40.00",
                    SettlementStatus.PENDING, createdAt);
            when(settlementRepository.findById(SETTLEMENT_ID)).thenReturn(Optional.of(entity));

            SettlementResponse response = settlementService.updateSettlementStatus(
                    SETTLEMENT_ID, SettlementStatus.COMPLETED);

            Settlement saved = captureSaved();

            assertThat(saved).isSameAs(entity);
            assertThat(saved.getStatus()).isEqualTo(SettlementStatus.COMPLETED);
            // Only the status changes.
            assertThat(saved.getSettlementId()).isEqualTo(SETTLEMENT_ID);
            assertThat(saved.getPaidBy()).isEqualTo("bob");
            assertThat(saved.getPaidTo()).isEqualTo("alice");
            assertThat(saved.getAmount()).isEqualByComparingTo("40.00");
            assertThat(saved.getCreatedAt()).isEqualTo(createdAt);

            assertResponseMatches(response, saved);
            assertThat(response.getStatus()).isEqualTo(SettlementStatus.COMPLETED);
        }

        @Test
        void findsBeforeSaving() {
            when(settlementRepository.findById(SETTLEMENT_ID)).thenReturn(Optional.of(
                    stored(SETTLEMENT_ID, "bob", "alice", "40.00",
                            SettlementStatus.PENDING, LocalDateTime.now())));

            settlementService.updateSettlementStatus(SETTLEMENT_ID, SettlementStatus.COMPLETED);

            InOrder order = inOrder(settlementRepository);
            order.verify(settlementRepository).findById(SETTLEMENT_ID);
            order.verify(settlementRepository).save(any(Settlement.class));
            verifyNoMoreInteractions(settlementRepository);
        }

        @Test
        void completedToCompletedIsAllowed() {
            when(settlementRepository.findById(SETTLEMENT_ID)).thenReturn(Optional.of(
                    stored(SETTLEMENT_ID, "bob", "alice", "40.00",
                            SettlementStatus.COMPLETED, LocalDateTime.now())));

            SettlementResponse response = settlementService.updateSettlementStatus(
                    SETTLEMENT_ID, SettlementStatus.COMPLETED);

            assertThat(response.getStatus()).isEqualTo(SettlementStatus.COMPLETED);
            assertThat(captureSaved().getStatus()).isEqualTo(SettlementStatus.COMPLETED);
        }
    }

    // ---------- delete ----------

    @Nested
    class DeleteSettlement {

        @Test
        void deletesTheFoundEntity() {
            Settlement entity = stored(SETTLEMENT_ID, "bob", "alice", "40.00",
                    SettlementStatus.PENDING, LocalDateTime.now());
            when(settlementRepository.findById(SETTLEMENT_ID)).thenReturn(Optional.of(entity));

            settlementService.deleteSettlement(SETTLEMENT_ID);

            InOrder order = inOrder(settlementRepository);
            order.verify(settlementRepository).findById(SETTLEMENT_ID);
            order.verify(settlementRepository).delete(entity);
            verify(settlementRepository, never()).save(any());
            verifyNoMoreInteractions(settlementRepository);
        }
    }
}
