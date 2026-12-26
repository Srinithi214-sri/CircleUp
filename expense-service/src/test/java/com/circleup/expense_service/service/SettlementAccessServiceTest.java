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

        @Test
        void anyMemberCanRecordAPaymentBetweenTwoMembers() {
            // who records the payment is not restricted; payer and receiver must be members
            Caller caller = caller(OWNER);
            groupServiceAnswers(caller);
            SettlementRequest request = request(MEMBER, OTHER_MEMBER);

            accessService.createSettlement(request, caller);

            verify(settlementService).createSettlement(request);
        }

        @Test
        void payerMustBeAMember() {
            Caller caller = caller(MEMBER);
            groupServiceAnswers(caller);

            assertThatThrownBy(() -> accessService.createSettlement(request(OUTSIDER, MEMBER), caller))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("The payer must be a member of the group");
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

        private static SettlementResponse completed() {
            SettlementResponse updated = new SettlementResponse();
            updated.setStatus(SettlementStatus.COMPLETED);
            return updated;
        }

        @Test
        void memberCanMarkAPendingSettlementCompletedAfterTheMembershipCheck() {
            Caller caller = caller(MEMBER);
            stored(MEMBER, OWNER, SettlementStatus.PENDING);
            groupServiceAnswers(caller);
            SettlementResponse updated = completed();
            when(settlementService.changeStatus(SETTLEMENT_ID, SettlementStatus.COMPLETED))
                    .thenReturn(new StatusChange(updated, true));

            assertThat(accessService.updateSettlementStatus(SETTLEMENT_ID, SettlementStatus.COMPLETED, caller))
                    .isSameAs(updated);

            InOrder order = inOrder(groupClient, settlementService, notificationClient);
            order.verify(groupClient).getGroup(GROUP, caller.token());
            order.verify(settlementService).changeStatus(SETTLEMENT_ID, SettlementStatus.COMPLETED);
            // The payer and the receiver hear about it only after the change is saved
            order.verify(notificationClient).paymentCompleted(updated, group(), caller);
        }

        @Test
        void receiverCanMarkCompleted() {
            Caller caller = caller(OTHER_MEMBER);
            stored(MEMBER, OTHER_MEMBER, SettlementStatus.PENDING);
            groupServiceAnswers(caller);
            SettlementResponse updated = completed();
            when(settlementService.changeStatus(SETTLEMENT_ID, SettlementStatus.COMPLETED))
                    .thenReturn(new StatusChange(updated, true));

            assertThat(accessService.updateSettlementStatus(SETTLEMENT_ID, SettlementStatus.COMPLETED, caller))
                    .isSameAs(updated);
        }

        // Not even the group's owner may, when the payment is between two other members
        @Test
        void memberWhoIsNeitherPayerNorReceiverIsRefusedAndNothingChanges() {
            Caller caller = caller(OWNER);
            stored(MEMBER, OTHER_MEMBER, SettlementStatus.PENDING);
            groupServiceAnswers(caller);

            assertThatThrownBy(() ->
                    accessService.updateSettlementStatus(SETTLEMENT_ID, SettlementStatus.COMPLETED, caller))
                    .isInstanceOf(OperationNotPermittedException.class)
                    .hasMessage("Only the payer or the receiver can mark this payment as paid");
            verify(settlementService, never()).changeStatus(any(), any());
            verifyNoInteractions(notificationClient);
        }

        @Test
        void alreadyCompletedSettlementIsAcceptedAgain() {
            Caller caller = caller(MEMBER);
            stored(MEMBER, OWNER, SettlementStatus.COMPLETED);
            groupServiceAnswers(caller);
            SettlementResponse updated = completed();
            when(settlementService.changeStatus(SETTLEMENT_ID, SettlementStatus.COMPLETED))
                    .thenReturn(new StatusChange(updated, false));

            assertThat(accessService.updateSettlementStatus(SETTLEMENT_ID, SettlementStatus.COMPLETED, caller)
                    .getStatus()).isEqualTo(SettlementStatus.COMPLETED);
            // Marking it as paid again notifies nobody a second time
            verifyNoInteractions(notificationClient);
        }

        @Test
        void cancelledSettlementStaysRejectedForAMember() {
            Caller caller = caller(MEMBER);
            stored(MEMBER, OWNER, SettlementStatus.CANCELLED);
            groupServiceAnswers(caller);
            when(settlementService.changeStatus(SETTLEMENT_ID, SettlementStatus.COMPLETED))
                    .thenThrow(new IllegalArgumentException("A cancelled settlement cannot be marked as COMPLETED"));

            assertThatThrownBy(() ->
                    accessService.updateSettlementStatus(SETTLEMENT_ID, SettlementStatus.COMPLETED, caller))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("A cancelled settlement cannot be marked as COMPLETED");
            verifyNoInteractions(notificationClient);
        }

        @Test
        void statusRulesStillApplyForAMember() {
            Caller caller = caller(MEMBER);
            stored(MEMBER, OWNER, SettlementStatus.PENDING);
            groupServiceAnswers(caller);
            when(settlementService.changeStatus(SETTLEMENT_ID, SettlementStatus.CANCELLED))
                    .thenThrow(new IllegalArgumentException("A settlement can only be marked as COMPLETED"));

            assertThatThrownBy(() ->
                    accessService.updateSettlementStatus(SETTLEMENT_ID, SettlementStatus.CANCELLED, caller))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("A settlement can only be marked as COMPLETED");
        }

        @Test
        void nonMemberGetsSettlementNotFoundAndNothingChanges() {
            Caller caller = caller(OUTSIDER);
            stored(MEMBER, OWNER, SettlementStatus.PENDING);
            groupServiceAnswers(caller);

            assertThatThrownBy(() ->
                    accessService.updateSettlementStatus(SETTLEMENT_ID, SettlementStatus.COMPLETED, caller))
                    .isInstanceOf(SettlementNotFoundException.class)
                    .hasMessage("Settlement not found");
            verify(settlementService, never()).changeStatus(any(), any());
            verifyNoInteractions(notificationClient);
        }

        @Test
        void groupHiddenByGroupServiceGivesSettlementNotFoundAndNothingChanges() {
            Caller caller = caller(OUTSIDER);
            stored(MEMBER, OWNER, SettlementStatus.PENDING);
            when(groupClient.getGroup(GROUP, caller.token())).thenThrow(new GroupNotAccessibleException());

            assertThatThrownBy(() ->
                    accessService.updateSettlementStatus(SETTLEMENT_ID, SettlementStatus.COMPLETED, caller))
                    .isInstanceOf(SettlementNotFoundException.class);
            verify(settlementService, never()).changeStatus(any(), any());
            verifyNoInteractions(notificationClient);
        }

        @Test
        void legacySettlementIsNotFoundWithoutAskingGroupService() {
            when(settlementService.getSettlementById(SETTLEMENT_ID)).thenReturn(foundSettlement(LEGACY_GROUP));

            assertThatThrownBy(() ->
                    accessService.updateSettlementStatus(SETTLEMENT_ID, SettlementStatus.COMPLETED, caller(MEMBER)))
                    .isInstanceOf(SettlementNotFoundException.class);
            verifyNoInteractions(groupClient);
            verify(settlementService, never()).changeStatus(any(), any());
            verifyNoInteractions(notificationClient);
        }

        @Test
        void missingSettlementIsNotFoundWithoutAskingGroupService() {
            when(settlementService.getSettlementById(SETTLEMENT_ID))
                    .thenThrow(new SettlementNotFoundException("Settlement not found"));

            assertThatThrownBy(() ->
                    accessService.updateSettlementStatus(SETTLEMENT_ID, SettlementStatus.COMPLETED, caller(MEMBER)))
                    .isInstanceOf(SettlementNotFoundException.class);
            verifyNoInteractions(groupClient);
            verify(settlementService, never()).changeStatus(any(), any());
            verifyNoInteractions(notificationClient);
        }

        @Test
        void groupServiceFailureStopsTheUpdate() {
            Caller caller = caller(MEMBER);
            stored(MEMBER, OWNER, SettlementStatus.PENDING);
            when(groupClient.getGroup(GROUP, caller.token())).thenThrow(new GroupServiceUnavailableException());

            assertThatThrownBy(() ->
                    accessService.updateSettlementStatus(SETTLEMENT_ID, SettlementStatus.COMPLETED, caller))
                    .isInstanceOf(GroupServiceUnavailableException.class);
            verify(settlementService, never()).changeStatus(any(), any());
            verifyNoInteractions(notificationClient);
        }
    }
}
