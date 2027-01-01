package com.circleup.expense_service.service;

import static com.circleup.expense_service.service.AccessTestFixtures.ADMIN;
import static com.circleup.expense_service.service.AccessTestFixtures.GROUP;
import static com.circleup.expense_service.service.AccessTestFixtures.LEGACY_GROUP;
import static com.circleup.expense_service.service.AccessTestFixtures.MEMBER;
import static com.circleup.expense_service.service.AccessTestFixtures.OTHER_GROUP;
import static com.circleup.expense_service.service.AccessTestFixtures.OTHER_MEMBER;
import static com.circleup.expense_service.service.AccessTestFixtures.OUTSIDER;
import static com.circleup.expense_service.service.AccessTestFixtures.OWNER;
import static com.circleup.expense_service.service.AccessTestFixtures.caller;
import static com.circleup.expense_service.service.AccessTestFixtures.group;
import static com.circleup.expense_service.service.AccessTestFixtures.id;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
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
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import com.circleup.expense_service.dto.BalanceResponse;
import com.circleup.expense_service.dto.DebtResponse;
import com.circleup.expense_service.dto.ExpenseRequest;
import com.circleup.expense_service.dto.ExpenseResponse;
import com.circleup.expense_service.dto.ExpenseShareRequest;
import com.circleup.expense_service.enums.SplitType;
import com.circleup.expense_service.exception.ExpenseNotFoundException;
import com.circleup.expense_service.exception.GroupNotAccessibleException;
import com.circleup.expense_service.exception.GroupServiceUnavailableException;
import com.circleup.expense_service.exception.OperationNotPermittedException;
import com.circleup.expense_service.group.GroupAccess;
import com.circleup.expense_service.group.GroupClient;
import com.circleup.expense_service.security.Caller;

@ExtendWith(MockitoExtension.class)
class ExpenseAccessServiceTest {

    private static final String EXPENSE_ID = "expense-1";

    @Mock
    private ExpenseService expenseService;

    @Mock
    private BalanceService balanceService;

    @Mock
    private GroupClient groupClient;

    @Mock
    private NotificationClient notificationClient;

    @Mock
    private ExpenseEvents expenseEvents;

    private ExpenseAccessService accessService;

    @BeforeEach
    void setUp() {
        accessService = new ExpenseAccessService(expenseService, balanceService, new GroupAccess(groupClient),
                notificationClient, expenseEvents);
    }

    // ---------- helpers ----------

    private static ExpenseRequest request(UUID groupId, UUID paidBy, UUID... participants) {
        ExpenseRequest request = new ExpenseRequest();
        request.setGroupId(id(groupId));
        request.setDescription("Dinner");
        request.setAmount(new java.math.BigDecimal("90.00"));
        request.setPaidBy(id(paidBy));
        request.setSplitType(SplitType.EQUAL);
        List<ExpenseShareRequest> shares = new ArrayList<>();
        for (UUID participant : participants) {
            ExpenseShareRequest share = new ExpenseShareRequest();
            share.setUserId(id(participant));
            shares.add(share);
        }
        request.setShares(shares);
        return request;
    }

    private void groupServiceAnswers(Caller caller) {
        when(groupClient.getGroup(GROUP, caller.token())).thenReturn(group());
    }

    private void groupServiceSaysNotFound(Caller caller) {
        when(groupClient.getGroup(GROUP, caller.token())).thenThrow(new GroupNotAccessibleException());
    }

    private void storedExpense(UUID createdBy) {
        when(expenseService.findExpenseAccess(EXPENSE_ID))
                .thenReturn(Optional.of(new ExpenseAccess(EXPENSE_ID, id(GROUP), createdBy)));
    }

    private void storedLegacyExpense() {
        when(expenseService.findExpenseAccess(EXPENSE_ID))
                .thenReturn(Optional.of(new ExpenseAccess(EXPENSE_ID, LEGACY_GROUP, null)));
    }

    // ---------- create ----------

    @Nested
    class Create {

        @Test
        void memberCreatesAndBecomesTheCreator() {
            Caller caller = caller(MEMBER);
            groupServiceAnswers(caller);
            ExpenseRequest request = request(GROUP, OWNER, OWNER, MEMBER, ADMIN);
            ExpenseResponse created = new ExpenseResponse();
            when(expenseService.createExpense(request, MEMBER)).thenReturn(created);

            assertThat(accessService.createExpense(request, caller)).isSameAs(created);

            // The caller's own token went to group-service, and the caller (not the payer) is the creator
            verify(groupClient).getGroup(GROUP, caller.token());
            verify(expenseService).createExpense(request, MEMBER);
        }

        @Test
        void notificationIsSentOnlyAfterTheExpenseIsSaved() {
            Caller caller = caller(MEMBER);
            groupServiceAnswers(caller);
            ExpenseRequest request = request(GROUP, MEMBER, MEMBER, OWNER);
            ExpenseResponse created = new ExpenseResponse();
            when(expenseService.createExpense(request, MEMBER)).thenReturn(created);

            assertThat(accessService.createExpense(request, caller)).isSameAs(created);

            InOrder order = inOrder(expenseService, notificationClient);
            order.verify(expenseService).createExpense(request, MEMBER);
            order.verify(notificationClient).expenseCreated(created, caller);
        }

        @Test
        void noNotificationWhenTheExpenseIsNotSaved() {
            Caller caller = caller(MEMBER);
            groupServiceAnswers(caller);
            ExpenseRequest request = request(GROUP, MEMBER, MEMBER);
            when(expenseService.createExpense(request, MEMBER)).thenThrow(new IllegalArgumentException("Invalid"));

            assertThatThrownBy(() -> accessService.createExpense(request, caller))
                    .isInstanceOf(IllegalArgumentException.class);
            verifyNoInteractions(notificationClient);
        }

        @Test
        void groupServiceIsAskedBeforeAnythingIsSaved() {
            Caller caller = caller(MEMBER);
            groupServiceAnswers(caller);
            ExpenseRequest request = request(GROUP, MEMBER, MEMBER);

            accessService.createExpense(request, caller);

            InOrder order = inOrder(groupClient, expenseService);
            order.verify(groupClient).getGroup(GROUP, caller.token());
            order.verify(expenseService).createExpense(request, MEMBER);
        }

        @Test
        void idsAreStoredInLowerCase() {
            Caller caller = caller(MEMBER);
            groupServiceAnswers(caller);
            ExpenseRequest request = request(GROUP, OWNER, OWNER, MEMBER);
            request.setGroupId(id(GROUP).toUpperCase(Locale.ROOT));
            request.setPaidBy(id(OWNER).toUpperCase(Locale.ROOT));
            request.getShares().get(1).setUserId(id(MEMBER).toUpperCase(Locale.ROOT));

            accessService.createExpense(request, caller);

            ArgumentCaptor<ExpenseRequest> saved = ArgumentCaptor.forClass(ExpenseRequest.class);
            verify(expenseService).createExpense(saved.capture(), any(UUID.class));
            assertThat(saved.getValue().getGroupId()).isEqualTo(id(GROUP));
            assertThat(saved.getValue().getPaidBy()).isEqualTo(id(OWNER));
            assertThat(saved.getValue().getShares()).extracting(ExpenseShareRequest::getUserId)
                    .containsExactly(id(OWNER), id(MEMBER));
        }

        @Test
        void nonMemberCallerGetsGroupNotFound() {
            Caller caller = caller(OUTSIDER);
            groupServiceSaysNotFound(caller);

            assertThatThrownBy(() -> accessService.createExpense(request(GROUP, OUTSIDER, OUTSIDER), caller))
                    .isInstanceOf(GroupNotAccessibleException.class);
            verify(expenseService, never()).createExpense(any(), any());
        }

        @Test
        void callerMissingFromTheMemberListIsNotTrusted() {
            Caller caller = caller(OUTSIDER);
            groupServiceAnswers(caller);

            assertThatThrownBy(() -> accessService.createExpense(request(GROUP, MEMBER, MEMBER), caller))
                    .isInstanceOf(GroupNotAccessibleException.class);
            verify(expenseService, never()).createExpense(any(), any());
        }

        @Test
        void payerMustBeAMember() {
            Caller caller = caller(MEMBER);
            groupServiceAnswers(caller);

            assertThatThrownBy(() -> accessService.createExpense(request(GROUP, OUTSIDER, MEMBER), caller))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("The payer must be a member of the group");
            verify(expenseService, never()).createExpense(any(), any());
        }

        @Test
        void everyParticipantMustBeAMember() {
            Caller caller = caller(MEMBER);
            groupServiceAnswers(caller);

            assertThatThrownBy(() ->
                    accessService.createExpense(request(GROUP, MEMBER, MEMBER, OUTSIDER), caller))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Every participant must be a member of the group");
            verify(expenseService, never()).createExpense(any(), any());
        }

        @Test
        void groupServiceFailureStopsTheCreate() {
            Caller caller = caller(MEMBER);
            when(groupClient.getGroup(GROUP, caller.token())).thenThrow(new GroupServiceUnavailableException());

            assertThatThrownBy(() -> accessService.createExpense(request(GROUP, MEMBER, MEMBER), caller))
                    .isInstanceOf(GroupServiceUnavailableException.class);
            verify(expenseService, never()).createExpense(any(), any());
        }
    }

    // ---------- reads: group members only ----------

    private static ExpenseResponse foundExpense(String groupId) {
        ExpenseResponse found = new ExpenseResponse();
        found.setGroupId(groupId);
        return found;
    }

    @Nested
    class ReadOne {

        @Test
        void memberCanRead() {
            Caller caller = caller(MEMBER);
            ExpenseResponse found = foundExpense(id(GROUP));
            when(expenseService.getExpenseById(EXPENSE_ID)).thenReturn(found);
            groupServiceAnswers(caller);

            assertThat(accessService.getExpenseById(EXPENSE_ID, caller)).isSameAs(found);
        }

        @Test
        void outsiderGetsExpenseNotFound() {
            Caller caller = caller(OUTSIDER);
            when(expenseService.getExpenseById(EXPENSE_ID)).thenReturn(foundExpense(id(GROUP)));
            groupServiceAnswers(caller);

            assertThatThrownBy(() -> accessService.getExpenseById(EXPENSE_ID, caller))
                    .isInstanceOf(ExpenseNotFoundException.class)
                    .hasMessage("Expense not found");
        }

        @Test
        void groupHiddenByGroupServiceGivesExpenseNotFound() {
            Caller caller = caller(OUTSIDER);
            when(expenseService.getExpenseById(EXPENSE_ID)).thenReturn(foundExpense(id(GROUP)));
            groupServiceSaysNotFound(caller);

            assertThatThrownBy(() -> accessService.getExpenseById(EXPENSE_ID, caller))
                    .isInstanceOf(ExpenseNotFoundException.class)
                    .hasMessage("Expense not found");
        }

        @Test
        void legacyExpenseIsNotFoundWithoutAskingGroupService() {
            when(expenseService.getExpenseById(EXPENSE_ID)).thenReturn(foundExpense(LEGACY_GROUP));

            assertThatThrownBy(() -> accessService.getExpenseById(EXPENSE_ID, caller(MEMBER)))
                    .isInstanceOf(ExpenseNotFoundException.class)
                    .hasMessage("Expense not found");
            verifyNoInteractions(groupClient);
        }

        @Test
        void missingExpenseIsNotFoundWithoutAskingGroupService() {
            when(expenseService.getExpenseById(EXPENSE_ID))
                    .thenThrow(new ExpenseNotFoundException("Expense not found"));

            assertThatThrownBy(() -> accessService.getExpenseById(EXPENSE_ID, caller(MEMBER)))
                    .isInstanceOf(ExpenseNotFoundException.class)
                    .hasMessage("Expense not found");
            verifyNoInteractions(groupClient);
        }

        @Test
        void groupServiceFailureIsNotHidden() {
            Caller caller = caller(MEMBER);
            when(expenseService.getExpenseById(EXPENSE_ID)).thenReturn(foundExpense(id(GROUP)));
            when(groupClient.getGroup(GROUP, caller.token())).thenThrow(new GroupServiceUnavailableException());

            assertThatThrownBy(() -> accessService.getExpenseById(EXPENSE_ID, caller))
                    .isInstanceOf(GroupServiceUnavailableException.class);
        }
    }

    @Nested
    class GroupHistory {

        @Test
        void memberGetsTheRequestedPageWithTheLowerCaseGroupId() {
            Caller caller = caller(MEMBER);
            Pageable pageable = PageRequest.of(2, 5);
            Page<ExpenseResponse> page = new PageImpl<>(List.of(), pageable, 11);
            groupServiceAnswers(caller);
            when(expenseService.getGroupExpenses(id(GROUP), pageable)).thenReturn(page);

            assertThat(accessService.getGroupExpenses(id(GROUP).toUpperCase(Locale.ROOT), pageable, caller))
                    .isSameAs(page);
        }

        @Test
        void outsiderGetsGroupNotFound() {
            Caller caller = caller(OUTSIDER);
            groupServiceAnswers(caller);

            assertThatThrownBy(() -> accessService.getGroupExpenses(id(GROUP), PageRequest.of(0, 10), caller))
                    .isInstanceOf(GroupNotAccessibleException.class)
                    .hasMessage("Group not found");
            verifyNoInteractions(expenseService);
        }

        @Test
        void groupHiddenByGroupServiceGivesGroupNotFound() {
            Caller caller = caller(OUTSIDER);
            groupServiceSaysNotFound(caller);

            assertThatThrownBy(() -> accessService.getGroupExpenses(id(GROUP), PageRequest.of(0, 10), caller))
                    .isInstanceOf(GroupNotAccessibleException.class);
            verifyNoInteractions(expenseService);
        }

        @Test
        void legacyGroupIdIsRejectedWithoutAskingGroupService() {
            assertThatThrownBy(() -> accessService.getGroupExpenses(LEGACY_GROUP, PageRequest.of(0, 10), caller(MEMBER)))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Group ID must be a valid UUID");
            verifyNoInteractions(expenseService, groupClient);
        }

        @ParameterizedTest
        @ValueSource(strings = {"", " ", "\t"})
        void blankGroupIdIsRejected(String groupId) {
            assertThatThrownBy(() -> accessService.getGroupExpenses(groupId, PageRequest.of(0, 10), caller(MEMBER)))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Group ID is required");
            verifyNoInteractions(expenseService, groupClient);
        }

        @Test
        void groupServiceFailureStopsTheRead() {
            Caller caller = caller(MEMBER);
            when(groupClient.getGroup(GROUP, caller.token())).thenThrow(new GroupServiceUnavailableException());

            assertThatThrownBy(() -> accessService.getGroupExpenses(id(GROUP), PageRequest.of(0, 10), caller))
                    .isInstanceOf(GroupServiceUnavailableException.class);
            verifyNoInteractions(expenseService);
        }
    }

    // ---------- edit ----------

    @Nested
    class Edit {

        @Test
        void creatorCanEdit() {
            Caller caller = caller(MEMBER);
            storedExpense(MEMBER);
            groupServiceAnswers(caller);
            ExpenseRequest request = request(GROUP, MEMBER, MEMBER, OTHER_MEMBER);

            accessService.updateExpense(EXPENSE_ID, request, caller);

            verify(expenseService).updateExpense(EXPENSE_ID, request,
                    new ExpenseAccess(EXPENSE_ID, id(GROUP), MEMBER));
        }

        @Test
        void ownerCanEditSomeoneElsesExpense() {
            Caller caller = caller(OWNER);
            storedExpense(MEMBER);
            groupServiceAnswers(caller);
            ExpenseRequest request = request(GROUP, MEMBER, MEMBER);

            accessService.updateExpense(EXPENSE_ID, request, caller);

            verify(expenseService).updateExpense(EXPENSE_ID, request,
                    new ExpenseAccess(EXPENSE_ID, id(GROUP), MEMBER));
        }

        @Test
        void adminIsNotTheOwner() {
            Caller caller = caller(ADMIN);
            storedExpense(MEMBER);
            groupServiceAnswers(caller);

            assertThatThrownBy(() ->
                    accessService.updateExpense(EXPENSE_ID, request(GROUP, MEMBER, MEMBER), caller))
                    .isInstanceOf(OperationNotPermittedException.class)
                    .hasMessage("Only the expense creator or the group owner can change this expense");
            verify(expenseService, never()).updateExpense(anyString(), any(), any());
        }

        @Test
        void anotherMemberCannotEdit() {
            Caller caller = caller(OTHER_MEMBER);
            storedExpense(MEMBER);
            groupServiceAnswers(caller);

            // even when they are the payer or a participant
            assertThatThrownBy(() -> accessService.updateExpense(
                    EXPENSE_ID, request(GROUP, OTHER_MEMBER, OTHER_MEMBER), caller))
                    .isInstanceOf(OperationNotPermittedException.class);
            verify(expenseService, never()).updateExpense(anyString(), any(), any());
        }

        @Test
        void expenseWithoutRecordedCreatorCanBeEditedByTheOwner() {
            Caller caller = caller(OWNER);
            storedExpense(null);
            groupServiceAnswers(caller);
            ExpenseRequest request = request(GROUP, MEMBER, MEMBER);

            accessService.updateExpense(EXPENSE_ID, request, caller);

            verify(expenseService).updateExpense(EXPENSE_ID, request,
                    new ExpenseAccess(EXPENSE_ID, id(GROUP), null));
        }

        @ParameterizedTest
        @ValueSource(strings = {"2d8b5c74-3f40-4e5d-8c1b-3a4f5e6d7c8b", "3e9c6d85-4051-4f6e-9d2c-4b5a6f7e8d9c"})
        void expenseWithoutRecordedCreatorCannotBeEditedByOthers(String userId) {
            Caller caller = caller(UUID.fromString(userId));
            storedExpense(null);
            groupServiceAnswers(caller);

            assertThatThrownBy(() -> accessService.updateExpense(
                    EXPENSE_ID, request(GROUP, caller.userId(), caller.userId()), caller))
                    .isInstanceOf(OperationNotPermittedException.class);
            verify(expenseService, never()).updateExpense(anyString(), any(), any());
        }

        @Test
        void expenseCannotMoveToAnotherGroup() {
            Caller caller = caller(MEMBER);
            storedExpense(MEMBER);
            groupServiceAnswers(caller);

            assertThatThrownBy(() ->
                    accessService.updateExpense(EXPENSE_ID, request(OTHER_GROUP, MEMBER, MEMBER), caller))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("An expense cannot be moved to another group");
            verify(expenseService, never()).updateExpense(anyString(), any(), any());
            // Only the expense's own group was ever asked about
            verify(groupClient, never()).getGroup(OTHER_GROUP, caller.token());
        }

        @Test
        void newPayerMustBeAMember() {
            Caller caller = caller(MEMBER);
            storedExpense(MEMBER);
            groupServiceAnswers(caller);

            assertThatThrownBy(() ->
                    accessService.updateExpense(EXPENSE_ID, request(GROUP, OUTSIDER, MEMBER), caller))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("The payer must be a member of the group");
            verify(expenseService, never()).updateExpense(anyString(), any(), any());
        }

        @Test
        void newParticipantsMustBeMembers() {
            Caller caller = caller(MEMBER);
            storedExpense(MEMBER);
            groupServiceAnswers(caller);

            assertThatThrownBy(() -> accessService.updateExpense(
                    EXPENSE_ID, request(GROUP, MEMBER, MEMBER, OUTSIDER), caller))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Every participant must be a member of the group");
        }

        @Test
        void nonMemberSeesExpenseNotFound() {
            Caller caller = caller(OUTSIDER);
            storedExpense(MEMBER);
            groupServiceSaysNotFound(caller);

            assertThatThrownBy(() ->
                    accessService.updateExpense(EXPENSE_ID, request(GROUP, MEMBER, MEMBER), caller))
                    .isInstanceOf(ExpenseNotFoundException.class);
            verify(expenseService, never()).updateExpense(anyString(), any(), any());
        }

        @Test
        void legacyExpenseIsNotFoundAndNeverSentToGroupService() {
            storedLegacyExpense();

            assertThatThrownBy(() ->
                    accessService.updateExpense(EXPENSE_ID, request(GROUP, OWNER, OWNER), caller(OWNER)))
                    .isInstanceOf(ExpenseNotFoundException.class);
            verifyNoInteractions(groupClient);
            verify(expenseService, never()).updateExpense(anyString(), any(), any());
        }

        @Test
        void checksHappenBeforeTheWrite() {
            Caller caller = caller(MEMBER);
            storedExpense(MEMBER);
            groupServiceAnswers(caller);
            ExpenseRequest request = request(GROUP, MEMBER, MEMBER);

            accessService.updateExpense(EXPENSE_ID, request, caller);

            InOrder order = inOrder(expenseService, groupClient);
            order.verify(expenseService).findExpenseAccess(EXPENSE_ID);
            order.verify(groupClient).getGroup(GROUP, caller.token());
            order.verify(expenseService).updateExpense(EXPENSE_ID, request,
                    new ExpenseAccess(EXPENSE_ID, id(GROUP), MEMBER));
        }

        @Test
        void groupServiceFailureStopsTheEdit() {
            Caller caller = caller(MEMBER);
            storedExpense(MEMBER);
            when(groupClient.getGroup(GROUP, caller.token())).thenThrow(new GroupServiceUnavailableException());

            assertThatThrownBy(() ->
                    accessService.updateExpense(EXPENSE_ID, request(GROUP, MEMBER, MEMBER), caller))
                    .isInstanceOf(GroupServiceUnavailableException.class);
            verify(expenseService, never()).updateExpense(anyString(), any(), any());
        }
    }

    // ---------- delete ----------

    @Nested
    class Delete {

        @Test
        void creatorCanDelete() {
            Caller caller = caller(MEMBER);
            storedExpense(MEMBER);
            groupServiceAnswers(caller);

            accessService.deleteExpense(EXPENSE_ID, caller);

            verify(expenseService).deleteExpense(EXPENSE_ID, new ExpenseAccess(EXPENSE_ID, id(GROUP), MEMBER));
        }

        @Test
        void ownerCanDelete() {
            Caller caller = caller(OWNER);
            storedExpense(MEMBER);
            groupServiceAnswers(caller);

            accessService.deleteExpense(EXPENSE_ID, caller);

            verify(expenseService).deleteExpense(EXPENSE_ID, new ExpenseAccess(EXPENSE_ID, id(GROUP), MEMBER));
        }

        @Test
        void ownerCanDeleteAnExpenseWithoutRecordedCreator() {
            Caller caller = caller(OWNER);
            storedExpense(null);
            groupServiceAnswers(caller);

            accessService.deleteExpense(EXPENSE_ID, caller);

            verify(expenseService).deleteExpense(EXPENSE_ID, new ExpenseAccess(EXPENSE_ID, id(GROUP), null));
        }

        @ParameterizedTest
        @ValueSource(strings = {"2d8b5c74-3f40-4e5d-8c1b-3a4f5e6d7c8b", "4fad7e96-5162-4a7f-8e3d-5c6b7a8f9e0d"})
        void adminAndOtherMembersCannotDelete(String userId) {
            Caller caller = caller(UUID.fromString(userId));
            storedExpense(MEMBER);
            groupServiceAnswers(caller);

            assertThatThrownBy(() -> accessService.deleteExpense(EXPENSE_ID, caller))
                    .isInstanceOf(OperationNotPermittedException.class);
            verify(expenseService, never()).deleteExpense(anyString(), any());
        }

        @Test
        void nonMemberSeesExpenseNotFound() {
            Caller caller = caller(OUTSIDER);
            storedExpense(MEMBER);
            groupServiceSaysNotFound(caller);

            assertThatThrownBy(() -> accessService.deleteExpense(EXPENSE_ID, caller))
                    .isInstanceOf(ExpenseNotFoundException.class);
            verify(expenseService, never()).deleteExpense(anyString(), any());
        }

        @Test
        void legacyExpenseIsNotFoundAndNeverSentToGroupService() {
            storedLegacyExpense();

            assertThatThrownBy(() -> accessService.deleteExpense(EXPENSE_ID, caller(OWNER)))
                    .isInstanceOf(ExpenseNotFoundException.class);
            verifyNoInteractions(groupClient);
            verify(expenseService, never()).deleteExpense(anyString(), any());
        }

        @Test
        void groupServiceFailureStopsTheDelete() {
            Caller caller = caller(OWNER);
            storedExpense(MEMBER);
            when(groupClient.getGroup(GROUP, caller.token())).thenThrow(new GroupServiceUnavailableException());

            assertThatThrownBy(() -> accessService.deleteExpense(EXPENSE_ID, caller))
                    .isInstanceOf(GroupServiceUnavailableException.class);
            verify(expenseService, never()).deleteExpense(anyString(), any());
        }
    }

    // ---------- debts and balances: group members only ----------

    @Nested
    class Debts {

        @Test
        void memberGetsTheGroupDebtsWithTheLowerCaseGroupId() {
            Caller caller = caller(MEMBER);
            List<DebtResponse> debts = List.of(new DebtResponse());
            groupServiceAnswers(caller);
            when(balanceService.getSimplifiedDebts(id(GROUP))).thenReturn(debts);

            assertThat(accessService.getSimplifiedDebts(id(GROUP).toUpperCase(Locale.ROOT), caller))
                    .isSameAs(debts);
        }

        @Test
        void outsiderGetsGroupNotFound() {
            Caller caller = caller(OUTSIDER);
            groupServiceAnswers(caller);

            assertThatThrownBy(() -> accessService.getSimplifiedDebts(id(GROUP), caller))
                    .isInstanceOf(GroupNotAccessibleException.class);
            verifyNoInteractions(balanceService);
        }

        @Test
        void legacyGroupIdIsRejectedWithoutAskingGroupService() {
            assertThatThrownBy(() -> accessService.getSimplifiedDebts(LEGACY_GROUP, caller(MEMBER)))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Group ID must be a valid UUID");
            verifyNoInteractions(balanceService, groupClient);
        }

        @Test
        void blankGroupIdIsRejected() {
            assertThatThrownBy(() -> accessService.getSimplifiedDebts(" ", caller(MEMBER)))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Group ID is required");
            verifyNoInteractions(balanceService, groupClient);
        }

        @Test
        void groupServiceFailureStopsTheRead() {
            Caller caller = caller(MEMBER);
            when(groupClient.getGroup(GROUP, caller.token())).thenThrow(new GroupServiceUnavailableException());

            assertThatThrownBy(() -> accessService.getSimplifiedDebts(id(GROUP), caller))
                    .isInstanceOf(GroupServiceUnavailableException.class);
            verifyNoInteractions(balanceService);
        }
    }

    @Nested
    class Balances {

        @Test
        void memberGetsTheGroupBalancesWithTheLowerCaseGroupId() {
            Caller caller = caller(MEMBER);
            List<BalanceResponse> balances = List.of(new BalanceResponse());
            groupServiceAnswers(caller);
            when(balanceService.getMemberBalances(id(GROUP))).thenReturn(balances);

            assertThat(accessService.getBalances(id(GROUP).toUpperCase(Locale.ROOT), caller)).isSameAs(balances);
        }

        @Test
        void groupHiddenByGroupServiceGivesGroupNotFound() {
            Caller caller = caller(OUTSIDER);
            groupServiceSaysNotFound(caller);

            assertThatThrownBy(() -> accessService.getBalances(id(GROUP), caller))
                    .isInstanceOf(GroupNotAccessibleException.class);
            verifyNoInteractions(balanceService);
        }

        @Test
        void legacyGroupIdIsRejectedWithoutAskingGroupService() {
            assertThatThrownBy(() -> accessService.getBalances(LEGACY_GROUP, caller(MEMBER)))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Group ID must be a valid UUID");
            verifyNoInteractions(balanceService, groupClient);
        }

        @Test
        void blankGroupIdIsRejected() {
            assertThatThrownBy(() -> accessService.getBalances("", caller(MEMBER)))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("Group ID is required");
            verifyNoInteractions(balanceService, groupClient);
        }
    }
}
