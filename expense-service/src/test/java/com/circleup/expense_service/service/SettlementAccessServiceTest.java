package com.circleup.expense_service.service;

import static com.circleup.expense_service.service.AccessTestFixtures.GROUP;
import static com.circleup.expense_service.service.AccessTestFixtures.LEGACY_GROUP;
import static com.circleup.expense_service.service.AccessTestFixtures.MEMBER;
import static com.circleup.expense_service.service.AccessTestFixtures.OTHER_MEMBER;
import static com.circleup.expense_service.service.AccessTestFixtures.OUTSIDER;
import static com.circleup.expense_service.service.AccessTestFixtures.OWNER;
import static com.circleup.expense_service.service.AccessTestFixtures.caller;
import static com.circleup.expense_service.service.AccessTestFixtures.group;
import static com.circleup.expense_service.service.AccessTestFixtures.id;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import com.circleup.expense_service.dto.SettlementRequest;
import com.circleup.expense_service.dto.SettlementResponse;
import com.circleup.expense_service.enums.SettlementStatus;
import com.circleup.expense_service.exception.GroupNotAccessibleException;
import com.circleup.expense_service.exception.GroupServiceUnavailableException;
import com.circleup.expense_service.exception.OperationNotPermittedException;
import com.circleup.expense_service.exception.SettlementNotFoundException;
import com.circleup.expense_service.exception.SettlementStateConflictException;
import com.circleup.expense_service.group.GroupAccess;
import com.circleup.expense_service.group.GroupClient;
import com.circleup.expense_service.security.Caller;

@ExtendWith(MockitoExtension.class)
class SettlementAccessServiceTest {

    private static final String SETTLEMENT_ID = "settlement-1";

    @Mock
    private SettlementService settlementService;

    @Mock
    private GroupClient groupClient;

    @Mock
    private NotificationClient notificationClient;

    private SettlementAccessService accessService;

    @BeforeEach
    void setUp() {
        accessService = new SettlementAccessService(settlementService, new GroupAccess(groupClient), notificationClient);
    }

    // ---------- helpers ----------

    private static SettlementRequest request(UUID paidBy, UUID paidTo) {
        SettlementRequest request = new SettlementRequest();
        request.setGroupId(id(GROUP));
        request.setPaidBy(id(paidBy));
        request.setPaidTo(id(paidTo));
        request.setAmount(new BigDecimal("25.00"));
        return request;
    }

    private void groupServiceAnswers(Caller caller) {
        when(groupClient.getGroup(GROUP, caller.token())).thenReturn(group());
    }

    private void groupServiceSaysNotFound(Caller caller) {
        when(groupClient.getGroup(GROUP, caller.token())).thenThrow(new GroupNotAccessibleException());
    }

    // ---------- record with an Idempotency-Key ----------

    @Nested
    class RecordWithIdempotencyKey {

        @Test
        void membershipIsCheckedBeforeTheKeyIsLookedUp() {
            Caller caller = caller(MEMBER);
            groupServiceAnswers(caller);
            SettlementRequest request = request(MEMBER, OTHER_MEMBER);
            RecordedSettlement recorded = new RecordedSettlement(new SettlementResponse(), false);
            when(settlementService.recordSettlement(request, "key-1")).thenReturn(recorded);

            assertThat(accessService.recordSettlement(request, "key-1", caller)).isSameAs(recorded);

            InOrder order = inOrder(groupClient, settlementService);
            order.verify(groupClient).getGroup(GROUP, caller.token());
            order.verify(settlementService).recordSettlement(request, "key-1");
        }

        @Test
        void anOutsiderCannotGetAPaymentBackByItsKey() {
            Caller caller = caller(OUTSIDER);
            groupServiceSaysNotFound(caller);

            assertThatThrownBy(() -> accessService.recordSettlement(request(MEMBER, OTHER_MEMBER), "key-1", caller))
                    .isInstanceOf(GroupNotAccessibleException.class);
            verifyNoInteractions(settlementService);
        }

        @Test
        void aCopyThatArrivedAtTheSameMomentGetsThePaymentTheOtherCopySaved() {
            // Both copies found no earlier payment; the database refused the second insert
            Caller caller = caller(MEMBER);
            groupServiceAnswers(caller);
            SettlementRequest request = request(MEMBER, OTHER_MEMBER);
            RecordedSettlement earlier = new RecordedSettlement(new SettlementResponse(), true);
            when(settlementService.recordSettlement(request, "key-1"))
                    .thenThrow(new DataIntegrityViolationException("uk_settlements_group_idempotency_key"));
            when(settlementService.findRecorded(request, "key-1")).thenReturn(Optional.of(earlier));

            assertThat(accessService.recordSettlement(request, "key-1", caller)).isSameAs(earlier);
        }

        @Test
        void aClashThatIsNotAboutTheKeyIsNotHidden() {
            Caller caller = caller(MEMBER);
            groupServiceAnswers(caller);
            SettlementRequest request = request(MEMBER, OTHER_MEMBER);
            DataIntegrityViolationException clash = new DataIntegrityViolationException("something else");
            when(settlementService.recordSettlement(request, "key-1")).thenThrow(clash);
            when(settlementService.findRecorded(request, "key-1")).thenReturn(Optional.empty());

            assertThatThrownBy(() -> accessService.recordSettlement(request, "key-1", caller)).isSameAs(clash);
        }

        @Test
        void onlyThePayerCanStartAnAttemptAndTheKeyIsNeverLookedUp() {
            Caller caller = caller(OTHER_MEMBER);
            groupServiceAnswers(caller);

            assertThatThrownBy(() -> accessService.recordSettlement(request(MEMBER, OTHER_MEMBER), "key-1", caller))
                    .isInstanceOf(OperationNotPermittedException.class)
                    .hasMessage("Only the payer can start a payment");
            verifyNoInteractions(settlementService);
        }

        @ParameterizedTest
        @ValueSource(strings = {"", "has spaces", "semi;colon", "ü"})
        void aKeyWithOtherCharactersIsRefusedBeforeAnythingElse(String key) {
            assertThatThrownBy(() -> accessService.recordSettlement(request(MEMBER, OTHER_MEMBER), key, caller(MEMBER)))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("Idempotency-Key");
            verifyNoInteractions(groupClient, settlementService);
        }

        @Test
        void aKeyLongerThan100CharactersIsRefused() {
            assertThatThrownBy(() -> accessService.recordSettlement(
                    request(MEMBER, OTHER_MEMBER), "k".repeat(101), caller(MEMBER)))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    // ---------- create ----------

    @Nested
    class Create {

        @Test
        void payerRecordsASettlementToAnotherMember() {
            Caller caller = caller(MEMBER);
            groupServiceAnswers(caller);
            SettlementRequest request = request(MEMBER, OTHER_MEMBER);
            SettlementResponse created = new SettlementResponse();
            when(settlementService.createSettlement(request)).thenReturn(created);

            assertThat(accessService.createSettlement(request, caller)).isSameAs(created);

            InOrder order = inOrder(groupClient, settlementService);
            order.verify(groupClient).getGroup(GROUP, caller.token());
            order.verify(settlementService).createSettlement(request);
        }

        @Test
        void idsAreStoredInLowerCase() {
            Caller caller = caller(MEMBER);
            groupServiceAnswers(caller);
            SettlementRequest request = request(MEMBER, OTHER_MEMBER);
            request.setGroupId(id(GROUP).toUpperCase(Locale.ROOT));
            request.setPaidBy(id(MEMBER).toUpperCase(Locale.ROOT));
            request.setPaidTo(id(OTHER_MEMBER).toUpperCase(Locale.ROOT));

            accessService.createSettlement(request, caller);

            assertThat(request.getGroupId()).isEqualTo(id(GROUP));
            assertThat(request.getPaidBy()).isEqualTo(id(MEMBER));
            assertThat(request.getPaidTo()).isEqualTo(id(OTHER_MEMBER));
            verify(settlementService).createSettlement(request);
        }

        // Not even the group's owner may record a payment between two other members
        @Test
        void aMemberWhoIsNotThePayerCannotRecordThePayment() {
            Caller caller = caller(OWNER);
            groupServiceAnswers(caller);

            assertThatThrownBy(() -> accessService.createSettlement(request(MEMBER, OTHER_MEMBER), caller))
                    .isInstanceOf(OperationNotPermittedException.class)
                    .hasMessage("Only the payer can start a payment");
            verify(settlementService, never()).createSettlement(any());
        }

        @Test
        void theReceiverCannotRecordThePaymentForThePayer() {
            Caller caller = caller(OTHER_MEMBER);
            groupServiceAnswers(caller);

            assertThatThrownBy(() -> accessService.createSettlement(request(MEMBER, OTHER_MEMBER), caller))
                    .isInstanceOf(OperationNotPermittedException.class)
                    .hasMessage("Only the payer can start a payment");
            verify(settlementService, never()).createSettlement(any());
        }

        // The payer is always the caller, who has passed the membership check, so a payer from
        // outside the group can only be named by someone else, and that is refused first
        @Test
        void aPaymentNamingAnOutsiderAsThePayerIsRefused() {
            Caller caller = caller(MEMBER);
            groupServiceAnswers(caller);

            assertThatThrownBy(() -> accessService.createSettlement(request(OUTSIDER, MEMBER), caller))
                    .isInstanceOf(OperationNotPermittedException.class)
                    .hasMessage("Only the payer can start a payment");
            verify(settlementService, never()).createSettlement(any());
        }

        @Test
        void receiverMustBeAMember() {
            Caller caller = caller(MEMBER);
            groupServiceAnswers(caller);

            assertThatThrownBy(() -> accessService.createSettlement(request(MEMBER, OUTSIDER), caller))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("The receiver must be a member of the group");
            verify(settlementService, never()).createSettlement(any());
        }

        @Test
        void nonMemberGetsGroupNotFound() {
            Caller caller = caller(OUTSIDER);
            groupServiceSaysNotFound(caller);

            assertThatThrownBy(() -> accessService.createSettlement(request(OUTSIDER, MEMBER), caller))
                    .isInstanceOf(GroupNotAccessibleException.class);
            verify(settlementService, never()).createSettlement(any());
        }

        @Test
        void groupServiceFailureStopsTheCreate() {
            Caller caller = caller(MEMBER);
            when(groupClient.getGroup(GROUP, caller.token())).thenThrow(new GroupServiceUnavailableException());

            assertThatThrownBy(() -> accessService.createSettlement(request(MEMBER, OTHER_MEMBER), caller))
                    .isInstanceOf(GroupServiceUnavailableException.class);
            verify(settlementService, never()).createSettlement(any());
        }
    }

    // ---------- read: group members only ----------

    private static SettlementResponse foundSettlement(String groupId) {
        SettlementResponse found = new SettlementResponse();
        found.setGroupId(groupId);
        return found;
    }

    @Nested
    class Read {

        @Test
        void memberCanRead() {
            Caller caller = caller(MEMBER);
            SettlementResponse found = foundSettlement(id(GROUP));
            when(settlementService.getSettlementById(SETTLEMENT_ID)).thenReturn(found);
            groupServiceAnswers(caller);

            assertThat(accessService.getSettlementById(SETTLEMENT_ID, caller)).isSameAs(found);
        }

        @Test
        void outsiderGetsSettlementNotFound() {
            Caller caller = caller(OUTSIDER);
            when(settlementService.getSettlementById(SETTLEMENT_ID)).thenReturn(foundSettlement(id(GROUP)));
            groupServiceAnswers(caller);

            assertThatThrownBy(() -> accessService.getSettlementById(SETTLEMENT_ID, caller))
                    .isInstanceOf(SettlementNotFoundException.class)
                    .hasMessage("Settlement not found");
        }

        @Test
        void groupHiddenByGroupServiceGivesSettlementNotFound() {
            Caller caller = caller(OUTSIDER);
            when(settlementService.getSettlementById(SETTLEMENT_ID)).thenReturn(foundSettlement(id(GROUP)));
            when(groupClient.getGroup(GROUP, caller.token())).thenThrow(new GroupNotAccessibleException());

            assertThatThrownBy(() -> accessService.getSettlementById(SETTLEMENT_ID, caller))
                    .isInstanceOf(SettlementNotFoundException.class)
                    .hasMessage("Settlement not found");
        }

        @Test
        void legacySettlementIsNotFoundWithoutAskingGroupService() {
            when(settlementService.getSettlementById(SETTLEMENT_ID)).thenReturn(foundSettlement(LEGACY_GROUP));

            assertThatThrownBy(() -> accessService.getSettlementById(SETTLEMENT_ID, caller(MEMBER)))
                    .isInstanceOf(SettlementNotFoundException.class)
                    .hasMessage("Settlement not found");
            verifyNoInteractions(groupClient);
        }

        @Test
        void missingSettlementIsNotFoundWithoutAskingGroupService() {
            when(settlementService.getSettlementById(SETTLEMENT_ID))
                    .thenThrow(new SettlementNotFoundException("Settlement not found"));

            assertThatThrownBy(() -> accessService.getSettlementById(SETTLEMENT_ID, caller(MEMBER)))
                    .isInstanceOf(SettlementNotFoundException.class);
            verifyNoInteractions(groupClient);
        }

        @Test
        void groupServiceFailureIsNotHidden() {
            Caller caller = caller(MEMBER);
            when(settlementService.getSettlementById(SETTLEMENT_ID)).thenReturn(foundSettlement(id(GROUP)));
            when(groupClient.getGroup(GROUP, caller.token())).thenThrow(new GroupServiceUnavailableException());

            assertThatThrownBy(() -> accessService.getSettlementById(SETTLEMENT_ID, caller))
                    .isInstanceOf(GroupServiceUnavailableException.class);
        }

        @Test
        void memberGetsGroupHistoryWithTheStoredLowerCaseGroupId() {
            Caller caller = caller(MEMBER);
            Pageable pageable = PageRequest.of(0, 10);
            Page<SettlementResponse> page = new PageImpl<>(List.of(new SettlementResponse()));
            groupServiceAnswers(caller);
            when(settlementService.getGroupSettlements(id(GROUP), pageable)).thenReturn(page);

            assertThat(accessService.getGroupSettlements(id(GROUP).toUpperCase(Locale.ROOT), pageable, caller))
                    .isSameAs(page);
        }

        @Test
        void outsiderGetsGroupNotFoundForTheHistory() {
            Caller caller = caller(OUTSIDER);
            groupServiceAnswers(caller);

            assertThatThrownBy(() -> accessService.getGroupSettlements(id(GROUP), PageRequest.of(0, 10), caller))
                    .isInstanceOf(GroupNotAccessibleException.class)
                    .hasMessage("Group not found");
            verifyNoInteractions(settlementService);
        }

        @Test
        void legacyGroupHistoryIsRejectedWithoutAskingGroupService() {
            assertThatThrownBy(() -> accessService.getGroupSettlements(LEGACY_GROUP, PageRequest.of(0, 10), caller(MEMBER)))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Group ID must be a valid UUID");
            verifyNoInteractions(settlementService, groupClient);
        }

        @Test
        void blankGroupIdIsRejected() {
            assertThatThrownBy(() -> accessService.getGroupSettlements(" ", PageRequest.of(0, 10), caller(MEMBER)))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Group ID is required");
            verifyNoInteractions(settlementService, groupClient);
        }

        @Test
        void groupServiceFailureStopsTheHistoryRead() {
            Caller caller = caller(MEMBER);
            when(groupClient.getGroup(GROUP, caller.token())).thenThrow(new GroupServiceUnavailableException());

            assertThatThrownBy(() -> accessService.getGroupSettlements(id(GROUP), PageRequest.of(0, 10), caller))
                    .isInstanceOf(GroupServiceUnavailableException.class);
            verifyNoInteractions(settlementService);
        }
    }

    // ---------- status: only the payer or the receiver ----------

    @Nested
    class Status {

        private SettlementResponse stored(UUID paidBy, UUID paidTo, SettlementStatus status) {
            SettlementResponse found = foundSettlement(id(GROUP));
            found.setPaidBy(id(paidBy));
            found.setPaidTo(id(paidTo));
            found.setStatus(status);
            when(settlementService.getSettlementById(SETTLEMENT_ID)).thenReturn(found);
            return found;
        }

        private static SettlementResponse withStatus(SettlementStatus status) {
            SettlementResponse updated = new SettlementResponse();
            updated.setStatus(status);
            return updated;
        }

        private SettlementResponse changes(SettlementStatus target, boolean changed) {
            SettlementResponse updated = withStatus(target);
            when(settlementService.changeStatus(SETTLEMENT_ID, target)).thenReturn(new StatusChange(updated, changed));
            return updated;
        }

        // ----- PENDING -> CLAIMED, by the payer -----

        @Test
        void thePayerClaimsAndTheReceiverIsNotifiedAfterTheChange() {
            Caller caller = caller(MEMBER);
            stored(MEMBER, OTHER_MEMBER, SettlementStatus.PENDING);
            groupServiceAnswers(caller);
            SettlementResponse updated = changes(SettlementStatus.CLAIMED, true);

            assertThat(accessService.claimPayment(SETTLEMENT_ID, caller)).isSameAs(updated);

            InOrder order = inOrder(groupClient, settlementService, notificationClient);
            order.verify(groupClient).getGroup(GROUP, caller.token());
            order.verify(settlementService).changeStatus(SETTLEMENT_ID, SettlementStatus.CLAIMED);
            // The receiver hears about it only after the change is saved
            order.verify(notificationClient).paymentClaimed(updated, group(), caller);
            verify(notificationClient, never()).paymentCancelled(any(), any(), any());
        }

        @Test
        void theReceiverCannotClaimAndNothingChanges() {
            Caller caller = caller(OTHER_MEMBER);
            stored(MEMBER, OTHER_MEMBER, SettlementStatus.PENDING);
            groupServiceAnswers(caller);

            assertThatThrownBy(() -> accessService.claimPayment(SETTLEMENT_ID, caller))
                    .isInstanceOf(OperationNotPermittedException.class)
                    .hasMessage("Only the payer can mark this payment as paid");
            verify(settlementService, never()).changeStatus(any(), any());
            verifyNoInteractions(notificationClient);
        }

        @Test
        void aRepeatedClaimNotifiesNobodyASecondTime() {
            Caller caller = caller(MEMBER);
            stored(MEMBER, OTHER_MEMBER, SettlementStatus.CLAIMED);
            groupServiceAnswers(caller);
            SettlementResponse updated = changes(SettlementStatus.CLAIMED, false);

            assertThat(accessService.claimPayment(SETTLEMENT_ID, caller)).isSameAs(updated);
            verifyNoInteractions(notificationClient);
        }

        // ----- CLAIMED -> SETTLED, by the receiver -----

        @Test
        void theReceiverConfirmsAndNobodyIsNotified() {
            Caller caller = caller(OTHER_MEMBER);
            stored(MEMBER, OTHER_MEMBER, SettlementStatus.CLAIMED);
            groupServiceAnswers(caller);
            SettlementResponse updated = changes(SettlementStatus.SETTLED, true);

            assertThat(accessService.confirmPayment(SETTLEMENT_ID, caller)).isSameAs(updated);

            InOrder order = inOrder(groupClient, settlementService);
            order.verify(groupClient).getGroup(GROUP, caller.token());
            order.verify(settlementService).changeStatus(SETTLEMENT_ID, SettlementStatus.SETTLED);
            verifyNoInteractions(notificationClient);
        }

        @Test
        void thePayerCannotConfirmAndNothingChanges() {
            Caller caller = caller(MEMBER);
            stored(MEMBER, OTHER_MEMBER, SettlementStatus.CLAIMED);
            groupServiceAnswers(caller);

            assertThatThrownBy(() -> accessService.confirmPayment(SETTLEMENT_ID, caller))
                    .isInstanceOf(OperationNotPermittedException.class)
                    .hasMessage("Only the receiver can confirm this payment");
            verify(settlementService, never()).changeStatus(any(), any());
            verifyNoInteractions(notificationClient);
        }

        // ----- CLAIMED -> CANCELLED, by the receiver -----

        @Test
        void theReceiverCancelsAndThePayerIsNotifiedAfterTheChange() {
            Caller caller = caller(OTHER_MEMBER);
            stored(MEMBER, OTHER_MEMBER, SettlementStatus.CLAIMED);
            groupServiceAnswers(caller);
            SettlementResponse updated = changes(SettlementStatus.CANCELLED, true);

            assertThat(accessService.cancelPayment(SETTLEMENT_ID, caller)).isSameAs(updated);

            InOrder order = inOrder(groupClient, settlementService, notificationClient);
            order.verify(groupClient).getGroup(GROUP, caller.token());
            order.verify(settlementService).changeStatus(SETTLEMENT_ID, SettlementStatus.CANCELLED);
            order.verify(notificationClient).paymentCancelled(updated, group(), caller);
            verify(notificationClient, never()).paymentClaimed(any(), any(), any());
        }

        @Test
        void thePayerCannotCancelAndNothingChanges() {
            Caller caller = caller(MEMBER);
            stored(MEMBER, OTHER_MEMBER, SettlementStatus.CLAIMED);
            groupServiceAnswers(caller);

            assertThatThrownBy(() -> accessService.cancelPayment(SETTLEMENT_ID, caller))
                    .isInstanceOf(OperationNotPermittedException.class)
                    .hasMessage("Only the receiver can cancel this payment");
            verify(settlementService, never()).changeStatus(any(), any());
            verifyNoInteractions(notificationClient);
        }

        @Test
        void aRepeatedCancellationNotifiesNobodyASecondTime() {
            Caller caller = caller(OTHER_MEMBER);
            stored(MEMBER, OTHER_MEMBER, SettlementStatus.CANCELLED);
            groupServiceAnswers(caller);
            changes(SettlementStatus.CANCELLED, false);

            accessService.cancelPayment(SETTLEMENT_ID, caller);

            verifyNoInteractions(notificationClient);
        }

        // ----- who else may not, and what else is refused -----

        // Not even the group's owner may, when the payment is between two other members
        @Test
        void memberWhoIsNeitherPayerNorReceiverIsRefusedEveryMoveAndNothingChanges() {
            Caller caller = caller(OWNER);
            stored(MEMBER, OTHER_MEMBER, SettlementStatus.CLAIMED);
            groupServiceAnswers(caller);

            assertThatThrownBy(() -> accessService.claimPayment(SETTLEMENT_ID, caller))
                    .isInstanceOf(OperationNotPermittedException.class)
                    .hasMessage("Only the payer can mark this payment as paid");
            assertThatThrownBy(() -> accessService.confirmPayment(SETTLEMENT_ID, caller))
                    .isInstanceOf(OperationNotPermittedException.class)
                    .hasMessage("Only the receiver can confirm this payment");
            assertThatThrownBy(() -> accessService.cancelPayment(SETTLEMENT_ID, caller))
                    .isInstanceOf(OperationNotPermittedException.class)
                    .hasMessage("Only the receiver can cancel this payment");
            verify(settlementService, never()).changeStatus(any(), any());
            verifyNoInteractions(notificationClient);
        }

        @Test
        void aMoveTheStatusDoesNotAllowIsAConflictAndNotifiesNobody() {
            Caller caller = caller(OTHER_MEMBER);
            stored(MEMBER, OTHER_MEMBER, SettlementStatus.CANCELLED);
            groupServiceAnswers(caller);
            SettlementStateConflictException conflict = new SettlementStateConflictException(
                    "This payment was cancelled, so it can't be confirmed as received.");
            when(settlementService.changeStatus(SETTLEMENT_ID, SettlementStatus.SETTLED)).thenThrow(conflict);

            assertThatThrownBy(() -> accessService.confirmPayment(SETTLEMENT_ID, caller)).isSameAs(conflict);
            verifyNoInteractions(notificationClient);
        }

        @Test
        void aClaimOfACancelledAttemptIsAConflictAndNotifiesNobody() {
            Caller caller = caller(MEMBER);
            stored(MEMBER, OTHER_MEMBER, SettlementStatus.CANCELLED);
            groupServiceAnswers(caller);
            SettlementStateConflictException conflict = new SettlementStateConflictException(
                    "This payment was cancelled, so it can't be marked as paid.");
            when(settlementService.changeStatus(SETTLEMENT_ID, SettlementStatus.CLAIMED)).thenThrow(conflict);

            assertThatThrownBy(() -> accessService.claimPayment(SETTLEMENT_ID, caller)).isSameAs(conflict);
            verifyNoInteractions(notificationClient);
        }

        // ----- the older PATCH .../status?status= route -----

        @Test
        void completedFromAnOlderClientMeansSettledAndIsForTheReceiver() {
            Caller caller = caller(OTHER_MEMBER);
            stored(MEMBER, OTHER_MEMBER, SettlementStatus.CLAIMED);
            groupServiceAnswers(caller);
            SettlementResponse updated = changes(SettlementStatus.SETTLED, true);

            assertThat(accessService.updateSettlementStatus(SETTLEMENT_ID, SettlementStatus.COMPLETED, caller))
                    .isSameAs(updated);
            verify(settlementService, never()).changeStatus(SETTLEMENT_ID, SettlementStatus.COMPLETED);
            verifyNoInteractions(notificationClient);
        }

        @Test
        void claimedThroughTheOlderRouteNotifiesTheReceiver() {
            Caller caller = caller(MEMBER);
            stored(MEMBER, OTHER_MEMBER, SettlementStatus.PENDING);
            groupServiceAnswers(caller);
            SettlementResponse updated = changes(SettlementStatus.CLAIMED, true);

            assertThat(accessService.updateSettlementStatus(SETTLEMENT_ID, SettlementStatus.CLAIMED, caller))
                    .isSameAs(updated);
            verify(notificationClient).paymentClaimed(updated, group(), caller);
        }

        @Test
        void cancelledThroughTheOlderRouteNotifiesThePayer() {
            Caller caller = caller(OTHER_MEMBER);
            stored(MEMBER, OTHER_MEMBER, SettlementStatus.CLAIMED);
            groupServiceAnswers(caller);
            SettlementResponse updated = changes(SettlementStatus.CANCELLED, true);

            assertThat(accessService.updateSettlementStatus(SETTLEMENT_ID, SettlementStatus.CANCELLED, caller))
                    .isSameAs(updated);
            verify(notificationClient).paymentCancelled(updated, group(), caller);
        }

        @Test
        void completedFromThePayerIsRefusedLikeAConfirmation() {
            Caller caller = caller(MEMBER);
            stored(MEMBER, OTHER_MEMBER, SettlementStatus.CLAIMED);
            groupServiceAnswers(caller);

            assertThatThrownBy(() ->
                    accessService.updateSettlementStatus(SETTLEMENT_ID, SettlementStatus.COMPLETED, caller))
                    .isInstanceOf(OperationNotPermittedException.class)
                    .hasMessage("Only the receiver can confirm this payment");
            verify(settlementService, never()).changeStatus(any(), any());
            verifyNoInteractions(notificationClient);
        }

        // The requested status is checked before the settlement is even looked up
        @Test
        void pendingIsRefusedBeforeAnythingElse() {
            assertThatThrownBy(() ->
                    accessService.updateSettlementStatus(SETTLEMENT_ID, SettlementStatus.PENDING, caller(MEMBER)))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("A settlement can only be marked as CLAIMED, SETTLED or CANCELLED");
            verifyNoInteractions(settlementService, groupClient, notificationClient);
        }

        @Test
        void aMissingStatusIsRefusedBeforeAnythingElse() {
            assertThatThrownBy(() ->
                    accessService.updateSettlementStatus(SETTLEMENT_ID, null, caller(MEMBER)))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Settlement status is required");
            verifyNoInteractions(settlementService, groupClient, notificationClient);
        }

        // ----- membership, as for every other read -----

        @ParameterizedTest
        @EnumSource(value = SettlementStatus.class, names = {"CLAIMED", "SETTLED", "CANCELLED"})
        void nonMemberGetsSettlementNotFoundAndNothingChanges(SettlementStatus target) {
            Caller caller = caller(OUTSIDER);
            stored(MEMBER, OTHER_MEMBER, SettlementStatus.PENDING);
            groupServiceAnswers(caller);

            assertThatThrownBy(() -> accessService.updateSettlementStatus(SETTLEMENT_ID, target, caller))
                    .isInstanceOf(SettlementNotFoundException.class)
                    .hasMessage("Settlement not found");
            verify(settlementService, never()).changeStatus(any(), any());
            verifyNoInteractions(notificationClient);
        }

        @Test
        void groupHiddenByGroupServiceGivesSettlementNotFoundAndNothingChanges() {
            Caller caller = caller(OUTSIDER);
            stored(MEMBER, OTHER_MEMBER, SettlementStatus.PENDING);
            when(groupClient.getGroup(GROUP, caller.token())).thenThrow(new GroupNotAccessibleException());

            assertThatThrownBy(() -> accessService.claimPayment(SETTLEMENT_ID, caller))
                    .isInstanceOf(SettlementNotFoundException.class);
            verify(settlementService, never()).changeStatus(any(), any());
            verifyNoInteractions(notificationClient);
        }

        @Test
        void legacySettlementIsNotFoundWithoutAskingGroupService() {
            when(settlementService.getSettlementById(SETTLEMENT_ID)).thenReturn(foundSettlement(LEGACY_GROUP));

            assertThatThrownBy(() -> accessService.claimPayment(SETTLEMENT_ID, caller(MEMBER)))
                    .isInstanceOf(SettlementNotFoundException.class);
            verifyNoInteractions(groupClient);
            verify(settlementService, never()).changeStatus(any(), any());
            verifyNoInteractions(notificationClient);
        }

        @Test
        void missingSettlementIsNotFoundWithoutAskingGroupService() {
            when(settlementService.getSettlementById(SETTLEMENT_ID))
                    .thenThrow(new SettlementNotFoundException("Settlement not found"));

            assertThatThrownBy(() -> accessService.confirmPayment(SETTLEMENT_ID, caller(OTHER_MEMBER)))
                    .isInstanceOf(SettlementNotFoundException.class);
            verifyNoInteractions(groupClient);
            verify(settlementService, never()).changeStatus(any(), any());
            verifyNoInteractions(notificationClient);
        }

        @Test
        void groupServiceFailureStopsTheUpdate() {
            Caller caller = caller(MEMBER);
            stored(MEMBER, OTHER_MEMBER, SettlementStatus.PENDING);
            when(groupClient.getGroup(GROUP, caller.token())).thenThrow(new GroupServiceUnavailableException());

            assertThatThrownBy(() -> accessService.claimPayment(SETTLEMENT_ID, caller))
                    .isInstanceOf(GroupServiceUnavailableException.class);
            verify(settlementService, never()).changeStatus(any(), any());
            verifyNoInteractions(notificationClient);
        }
    }
}
