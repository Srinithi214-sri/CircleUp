package com.example.circleup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.contains;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.grpc.test.autoconfigure.LocalGrpcServerPort;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.example.circleup.dto.NotificationResponse;
import com.example.circleup.grpc.ChatMessageNotificationRequest;
import com.example.circleup.grpc.ExpenseCreatedRequest;
import com.example.circleup.grpc.NotificationSenderGrpc;
import com.example.circleup.grpc.NotificationType;
import com.example.circleup.grpc.PaymentCompletedRequest;
import com.example.circleup.grpc.SendNotificationRequest;
import com.example.circleup.service.NotificationCleanup;
import com.example.circleup.service.NotificationService;
import com.jayway.jsonpath.JsonPath;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Metadata;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.MetadataUtils;

//Sends notifications over real gRPC calls, then reads them over REST
class NotificationTest extends IntegrationTest {

	private static final FakeGroupService GROUP_SERVICE = new FakeGroupService();

	private final UUID asha = UUID.randomUUID();
	private final UUID ravi = UUID.randomUUID();
	private final UUID meera = UUID.randomUUID();
	private final UUID outsider = UUID.randomUUID();
	private final String groupId = UUID.randomUUID().toString();

	@LocalGrpcServerPort
	private int grpcPort;

	@Autowired
	private NotificationService notificationService;

	@Autowired
	private NotificationCleanup cleanup;

	@Autowired
	private JdbcTemplate jdbc;

	private ManagedChannel channel;

	@DynamicPropertySource
	static void groupServiceAddress(DynamicPropertyRegistry registry) {
		registry.add("spring.grpc.client.channel.groups.target",
				() -> "static://localhost:" + GROUP_SERVICE.port());
	}

	@BeforeEach
	void setUp() {
		channel = ManagedChannelBuilder.forAddress("localhost", grpcPort).usePlaintext().build();
		GROUP_SERVICE.groups.put(groupId, List.of(asha, ravi, meera));
		GROUP_SERVICE.hangs = false;
	}

	@AfterEach
	void tearDown() {
		channel.shutdownNow();
	}

	@Test
	void notifiesEveryMemberExceptTheSender() throws Exception {
		String expenseId = UUID.randomUUID().toString();
		String token = token(asha);

		int count = stub(token).sendNotification(valid().setReferenceId(expenseId).build()).getNotifiedCount();

		assertThat(count).isEqualTo(2);
		assertThat(GROUP_SERVICE.lastAuthorization).isEqualTo("Bearer " + token);
		for (UUID recipient : List.of(ravi, meera)) {
			mockMvc.perform(as(recipient, get("/notifications")))
					.andExpect(status().isOk())
					.andExpect(jsonPath("$.length()").value(1))
					.andExpect(jsonPath("$[0].message").value("Asha added Dinner"))
					.andExpect(jsonPath("$[0].type").value("EXPENSE"))
					.andExpect(jsonPath("$[0].groupId").value(groupId))
					.andExpect(jsonPath("$[0].senderId").value(asha.toString()))
					.andExpect(jsonPath("$[0].referenceId").value(expenseId))
					.andExpect(jsonPath("$[0].read").value(false))
					.andExpect(jsonPath("$[0].createdAt").exists())
					.andExpect(jsonPath("$[0].recipientId").doesNotExist());
		}
		expectCount(asha, 0);
		expectCount(outsider, 0);
	}

	@Test
	void pushesEachNewNotificationLiveToItsRecipient() throws Exception {
		stub(token(asha)).sendNotification(valid().build());

		ArgumentCaptor<NotificationResponse> pushed = ArgumentCaptor.forClass(NotificationResponse.class);
		verify(realtimeEvents).publishToUser(eq(ravi), eq("NOTIFICATION_CREATED"), pushed.capture());
		verify(realtimeEvents).publishToUser(eq(meera), eq("NOTIFICATION_CREATED"), any());
		verifyNoMoreInteractions(realtimeEvents);
		//The pushed notification is the saved one, the same as GET /notifications returns
		String listed = mockMvc.perform(as(ravi, get("/notifications"))).andReturn().getResponse().getContentAsString();
		assertThat(pushed.getValue().id().toString()).isEqualTo(JsonPath.read(listed, "$[0].id"));
		assertThat(pushed.getValue().message()).isEqualTo("Asha added Dinner");
	}

	@Test
	void pushesNothingWhenNothingIsSaved() {
		expectStatus(Status.Code.PERMISSION_DENIED, token(outsider), valid());
		verifyNoInteractions(realtimeEvents);
	}

	@Test
	void listsNewestFirst() throws Exception {
		stub(token(asha)).sendNotification(valid().setMessage("first").build());
		stub(token(asha)).sendNotification(valid().setMessage("second").build());

		mockMvc.perform(as(ravi, get("/notifications")))
				.andExpect(jsonPath("$[0].message").value("second"))
				.andExpect(jsonPath("$[1].message").value("first"));
	}

	@Test
	void onlyTheRecipientCanMarkItAsRead() throws Exception {
		stub(token(asha)).sendNotification(valid().build());
		String response = mockMvc.perform(as(ravi, get("/notifications")))
				.andReturn().getResponse().getContentAsString();
		String path = "/notifications/" + JsonPath.read(response, "$[0].id") + "/read";

		mockMvc.perform(as(meera, patch(path))).andExpect(status().isNotFound());
		mockMvc.perform(as(ravi, patch(path))).andExpect(status().isOk()).andExpect(jsonPath("$.read").value(true));

		mockMvc.perform(as(ravi, get("/notifications"))).andExpect(jsonPath("$[0].read").value(true));
		mockMvc.perform(as(meera, get("/notifications"))).andExpect(jsonPath("$[0].read").value(false));
	}

	@Test
	void marksAllOfYourOwnAsRead() throws Exception {
		stub(token(asha)).sendNotification(valid().build());
		stub(token(asha)).sendNotification(valid().build());

		mockMvc.perform(as(ravi, patch("/notifications/read"))).andExpect(status().isNoContent());

		mockMvc.perform(as(ravi, get("/notifications")))
				.andExpect(jsonPath("$[0].read").value(true))
				.andExpect(jsonPath("$[1].read").value(true));
		mockMvc.perform(as(meera, get("/notifications"))).andExpect(jsonPath("$[0].read").value(false));
	}

	@Test
	void marksOneCircleAsReadAndCountsWhatIsLeft() throws Exception {
		String otherGroup = UUID.randomUUID().toString();
		GROUP_SERVICE.groups.put(otherGroup, List.of(asha, ravi));
		stub(token(asha)).sendNotification(valid().build());
		stub(token(asha)).sendNotification(valid().build());
		stub(token(asha)).sendNotification(valid().setGroupId(otherGroup).build());
		expectUnread(ravi, 3);

		mockMvc.perform(as(ravi, patch("/notifications/groups/" + groupId + "/read"))).andExpect(status().isNoContent());
		expectUnread(ravi, 1);
		expectUnread(meera, 2);

		//A muted circle does not count
		mockMvc.perform(as(ravi, put("/notifications/preferences/muted-groups/" + otherGroup)));
		expectUnread(ravi, 0);
	}

	@Test
	void olderNotificationsCanBeReadPageByPage() throws Exception {
		for (int i = 1; i <= 5; i++) {
			stub(token(asha)).sendNotification(valid().setMessage("number " + i).build());
		}

		String first = mockMvc.perform(as(ravi, get("/notifications?limit=2")))
				.andExpect(jsonPath("$[*].message", contains("number 5", "number 4")))
				.andReturn().getResponse().getContentAsString();
		//One that arrives in between does not shift the next page
		stub(token(asha)).sendNotification(valid().setMessage("number 6").build());
		String last = JsonPath.read(first, "$[1].id");
		mockMvc.perform(as(ravi, get("/notifications?limit=10&before=" + last)))
				.andExpect(jsonPath("$[*].message", contains("number 3", "number 2", "number 1")));

		//Someone else's notification, or too many at once
		mockMvc.perform(as(meera, get("/notifications?before=" + last))).andExpect(status().isNotFound());
		mockMvc.perform(as(ravi, get("/notifications?limit=51"))).andExpect(status().isBadRequest());
	}

	@Test
	void oldNotificationsAreDeletedAtNight() throws Exception {
		stub(token(asha)).sendNotification(valid().setMessage("old").build());
		jdbc.update("update notifications set created_at = now() - interval '91 days' where group_id = ?::uuid", groupId);
		stub(token(asha)).sendNotification(valid().setMessage("new").build());

		cleanup.deleteOld();

		mockMvc.perform(as(ravi, get("/notifications"))).andExpect(jsonPath("$[*].message", contains("new")));
	}

	private void expectUnread(UUID user, int count) throws Exception {
		mockMvc.perform(as(user, get("/notifications/unread-count"))).andExpect(jsonPath("$.unread").value(count));
	}

	@Test
	void aTypeSomeoneTurnedOffIsNotSavedForThem() throws Exception {
		mockMvc.perform(as(ravi, get("/notifications/preferences")))
				.andExpect(jsonPath("$.disabledTypes").isEmpty())
				.andExpect(jsonPath("$.mutedGroupIds").isEmpty());
		mockMvc.perform(disableTypes(ravi, "\"EXPENSE\", \"CHAT\"")).andExpect(status().isOk());

		assertThat(stub(token(asha)).sendNotification(valid().build()).getNotifiedCount()).isEqualTo(1);
		expectCount(ravi, 0);
		expectCount(meera, 1);

		//Other types still arrive, and turning it back on works
		stub(token(asha)).sendNotification(valid().setType(NotificationType.EVENT).build());
		expectCount(ravi, 1);
		mockMvc.perform(disableTypes(ravi, "\"CHAT\""))
				.andExpect(jsonPath("$.disabledTypes.length()").value(1))
				.andExpect(jsonPath("$.disabledTypes[0]").value("CHAT"));
		stub(token(asha)).sendNotification(valid().build());
		expectCount(ravi, 2);
	}

	@Test
	void rejectsAnUnknownType() throws Exception {
		mockMvc.perform(disableTypes(ravi, "\"LUNCH\"")).andExpect(status().isBadRequest());
	}

	@Test
	void aMutedGroupStillFillsTheListUntilUnmutedOrDeleted() throws Exception {
		String mute = "/notifications/preferences/muted-groups/" + groupId;
		mockMvc.perform(as(ravi, put(mute))).andExpect(status().isNoContent());
		mockMvc.perform(as(ravi, put(mute))).andExpect(status().isNoContent());

		stub(token(asha)).sendNotification(valid().build());
		expectCount(ravi, 1);
		expectMuted(ravi, 1);
		expectMuted(meera, 0);

		mockMvc.perform(as(ravi, delete(mute))).andExpect(status().isNoContent());
		expectMuted(ravi, 0);

		mockMvc.perform(as(ravi, put(mute)));
		notificationService.deleteForGroup(UUID.fromString(groupId));
		expectMuted(ravi, 0);
	}

	private MockHttpServletRequestBuilder disableTypes(UUID user, String types) throws Exception {
		return as(user, put("/notifications/preferences/disabled-types"))
				.contentType(MediaType.APPLICATION_JSON).content("{\"disabledTypes\": [" + types + "]}");
	}

	private void expectMuted(UUID user, int count) throws Exception {
		mockMvc.perform(as(user, get("/notifications/preferences")))
				.andExpect(jsonPath("$.mutedGroupIds.length()").value(count));
	}

	@Test
	void rejectsSendersWhoAreNotMembers() throws Exception {
		expectStatus(Status.Code.PERMISSION_DENIED, token(outsider), valid());
		expectCount(ravi, 0);
	}

	@Test
	void rejectsInvalidRequests() {
		Status.Code invalid = Status.Code.INVALID_ARGUMENT;
		expectStatus(invalid, token(asha), valid().setGroupId("abc"));
		expectStatus(invalid, token(asha), valid().setReferenceId("abc"));
		expectStatus(invalid, token(asha), valid().clearType());
		expectStatus(invalid, token(asha), valid().setTypeValue(99));
		expectStatus(invalid, token(asha), valid().setMessage(" "));
		expectStatus(invalid, token(asha), valid().setMessage("x".repeat(501)));
	}

	@Test
	void passesOnErrorsFromGroupService() {
		expectStatus(Status.Code.NOT_FOUND, token(asha), valid().setGroupId(UUID.randomUUID().toString()));
		GROUP_SERVICE.hangs = true;
		expectStatus(Status.Code.DEADLINE_EXCEEDED, token(asha), valid());
	}

	@Test
	void rejectsCallsWithoutAValidToken() throws Exception {
		assertThatThrownBy(() -> NotificationSenderGrpc.newBlockingStub(channel).sendNotification(valid().build()))
				.isInstanceOfSatisfying(StatusRuntimeException.class,
						e -> assertThat(e.getStatus().getCode()).isEqualTo(Status.Code.UNAUTHENTICATED));
		expectStatus(Status.Code.UNAUTHENTICATED, token("not-a-uuid"), valid());
		mockMvc.perform(get("/notifications")).andExpect(status().isUnauthorized());
	}

	@Test
	void expenseCreatedNotifiesParticipantsWhoAreMembersExceptTheCreator() throws Exception {
		String expenseId = UUID.randomUUID().toString();
		String token = token(asha);
		ExpenseCreatedRequest request = expenseCreated(asha, expenseId)
				.addParticipantIds(asha.toString()).addParticipantIds(ravi.toString())
				.addParticipantIds(outsider.toString()).build();

		int count = stub(token).expenseCreated(request).getNotifiedCount();

		assertThat(count).isEqualTo(1);
		assertThat(GROUP_SERVICE.lastAuthorization).isEqualTo("Bearer " + token);
		mockMvc.perform(as(ravi, get("/notifications")))
				.andExpect(jsonPath("$.length()").value(1))
				.andExpect(jsonPath("$[0].message").value("New expense: Dinner (90.00)"))
				.andExpect(jsonPath("$[0].type").value("EXPENSE"))
				.andExpect(jsonPath("$[0].groupId").value(groupId))
				.andExpect(jsonPath("$[0].senderId").value(asha.toString()))
				.andExpect(jsonPath("$[0].referenceId").value(expenseId));
		//meera is a member but not a participant; outsider is a participant but not a member
		expectCount(meera, 0);
		expectCount(asha, 0);
		expectCount(outsider, 0);
	}

	@Test
	void expenseCreatedRejectsACreatorWhoIsNotTheCaller() throws Exception {
		ExpenseCreatedRequest request = expenseCreated(asha, UUID.randomUUID().toString())
				.addParticipantIds(meera.toString()).build();

		assertThatThrownBy(() -> stub(token(ravi)).expenseCreated(request))
				.isInstanceOfSatisfying(StatusRuntimeException.class,
						e -> assertThat(e.getStatus().getCode()).isEqualTo(Status.Code.PERMISSION_DENIED));
		expectCount(meera, 0);
	}

	@Test
	void paymentCompletedTellsThePayerAndTheReceiverInTheirOwnWords() throws Exception {
		String settlementId = UUID.randomUUID().toString();

		//Asha marks Ravi's payment to Meera as paid
		int count = stub(token(asha)).paymentCompleted(payment(settlementId, ravi, meera).build()).getNotifiedCount();

		assertThat(count).isEqualTo(2);
		mockMvc.perform(as(meera, get("/notifications")))
				.andExpect(jsonPath("$.length()").value(1))
				.andExpect(jsonPath("$[0].message").value("Ravi paid you 500.00"))
				.andExpect(jsonPath("$[0].type").value("PAYMENT"))
				.andExpect(jsonPath("$[0].groupId").value(groupId))
				.andExpect(jsonPath("$[0].senderId").value(asha.toString()))
				.andExpect(jsonPath("$[0].referenceId").value(settlementId));
		mockMvc.perform(as(ravi, get("/notifications")))
				.andExpect(jsonPath("$.length()").value(1))
				.andExpect(jsonPath("$[0].message").value("Your payment of 500.00 to Meera was marked as paid"));
		expectCount(asha, 0);
	}

	@Test
	void paymentCompletedSkipsWhoeverMarkedItAndNonMembers() throws Exception {
		//The receiver confirms the money arrived: only the payer hears about it
		assertThat(stub(token(meera)).paymentCompleted(payment(UUID.randomUUID().toString(), ravi, meera).build())
				.getNotifiedCount()).isEqualTo(1);
		expectCount(meera, 0);

		//Someone who has left the group is not notified
		assertThat(stub(token(asha)).paymentCompleted(payment(UUID.randomUUID().toString(), outsider, meera).build())
				.getNotifiedCount()).isEqualTo(1);
		expectCount(outsider, 0);
	}

	@Test
	void paymentCompletedWorksWithoutNames() throws Exception {
		stub(token(asha)).paymentCompleted(payment(UUID.randomUUID().toString(), ravi, meera)
				.clearPayerName().setReceiverName("   ").build());

		mockMvc.perform(as(meera, get("/notifications")))
				.andExpect(jsonPath("$[0].message").value("A member paid you 500.00"));
		mockMvc.perform(as(ravi, get("/notifications")))
				.andExpect(jsonPath("$[0].message").value("Your payment of 500.00 to a member was marked as paid"));
	}

	@Test
	void paymentCompletedRejectsInvalidRequests() throws Exception {
		String settlementId = UUID.randomUUID().toString();
		Status.Code invalid = Status.Code.INVALID_ARGUMENT;
		expectPaymentStatus(invalid, token(asha), payment("abc", ravi, meera));
		expectPaymentStatus(invalid, token(asha), payment(settlementId, ravi, meera).setPaidTo("abc"));
		expectPaymentStatus(invalid, token(asha), payment(settlementId, ravi, ravi));
		expectPaymentStatus(invalid, token(asha), payment(settlementId, ravi, meera).setAmountCents(0));
		expectPaymentStatus(Status.Code.PERMISSION_DENIED, token(outsider), payment(settlementId, ravi, meera));
		expectCount(ravi, 0);
		expectCount(meera, 0);
	}

	@Test
	void chatMessageSentDoesNotCreateGeneralBellNotifications() throws Exception {
		ChatMessageNotificationRequest request = ChatMessageNotificationRequest.newBuilder()
				.setGroupId(groupId)
				.setSenderName("Asha")
				.setPreview("   See   you at 7pm!   ")
				.addAllRecipientIds(List.of(ravi.toString(), asha.toString(), outsider.toString()))
				.build();

		int count = stub(token(asha)).chatMessageSent(request).getNotifiedCount();

		assertThat(count).isZero();
		expectCount(ravi, 0);
		expectCount(meera, 0);
		expectCount(asha, 0);
		expectCount(outsider, 0);
	}

	@Test
	void existingChatRowsAreHiddenFromListAndUntouchedByMarkAllRead() throws Exception {
		// Seed a legacy CHAT row directly through NotificationService (simulating existing rows in notify_db).
		notificationService.notifyUsers(
				java.util.Set.of(ravi), UUID.fromString(groupId), asha, "CHAT", null, id -> "Asha: old chat");
		stub(token(asha)).sendNotification(valid().setType(NotificationType.EVENT).setMessage("New match").build());

		// General list shows only the EVENT row; legacy CHAT row is hidden.
		mockMvc.perform(as(ravi, get("/notifications")))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.length()").value(1))
				.andExpect(jsonPath("$[0].type").value("EVENT"))
				.andExpect(jsonPath("$[0].message").value("New match"));

		// markAllAsRead marks EVENT read without deleting or touching the legacy CHAT row.
		mockMvc.perform(as(ravi, patch("/notifications/read"))).andExpect(status().isNoContent());
		mockMvc.perform(as(ravi, get("/notifications")))
				.andExpect(jsonPath("$.length()").value(1))
				.andExpect(jsonPath("$[0].read").value(true));
	}

	@Test
	void chatMessageSentHandlesEmptyRecipientsAndRejectsInvalidRequests() throws Exception {
		int empty = stub(token(asha)).chatMessageSent(ChatMessageNotificationRequest.newBuilder()
				.setGroupId(groupId).setSenderName("Asha").setPreview("hi").build()).getNotifiedCount();
		assertThat(empty).isZero();

		assertThatThrownBy(() -> stub(token(asha)).chatMessageSent(ChatMessageNotificationRequest.newBuilder()
				.setGroupId(groupId).setSenderName("Asha").setPreview("   ")
				.addRecipientIds(ravi.toString()).build()))
				.isInstanceOfSatisfying(StatusRuntimeException.class,
						e -> assertThat(e.getStatus().getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT));
	}

	private PaymentCompletedRequest.Builder payment(String settlementId, UUID paidBy, UUID paidTo) {
		return PaymentCompletedRequest.newBuilder().setSettlementId(settlementId).setGroupId(groupId)
				.setPaidBy(paidBy.toString()).setPaidTo(paidTo.toString()).setAmountCents(50000)
				.setPayerName(nameOf(paidBy)).setReceiverName(nameOf(paidTo));
	}

	private String nameOf(UUID user) {
		return user.equals(ravi) ? "Ravi" : user.equals(meera) ? "Meera" : user.equals(asha) ? "Asha" : "Someone";
	}

	private void expectPaymentStatus(Status.Code expected, String token, PaymentCompletedRequest.Builder request) {
		assertThatThrownBy(() -> stub(token).paymentCompleted(request.build()))
				.isInstanceOfSatisfying(StatusRuntimeException.class,
						e -> assertThat(e.getStatus().getCode()).isEqualTo(expected));
	}

	private ExpenseCreatedRequest.Builder expenseCreated(UUID creator, String expenseId) {
		return ExpenseCreatedRequest.newBuilder().setExpenseId(expenseId).setGroupId(groupId)
				.setCreatorId(creator.toString()).setTitle("Dinner").setAmountCents(9000);
	}

	private SendNotificationRequest.Builder valid() {
		return SendNotificationRequest.newBuilder()
				.setGroupId(groupId).setType(NotificationType.EXPENSE).setMessage("Asha added Dinner");
	}

	private void expectCount(UUID userId, int count) throws Exception {
		mockMvc.perform(as(userId, get("/notifications"))).andExpect(jsonPath("$.length()").value(count));
	}

	private void expectStatus(Status.Code expected, String token, SendNotificationRequest.Builder request) {
		assertThatThrownBy(() -> stub(token).sendNotification(request.build()))
				.isInstanceOfSatisfying(StatusRuntimeException.class,
						e -> assertThat(e.getStatus().getCode()).isEqualTo(expected));
	}

	private NotificationSenderGrpc.NotificationSenderBlockingStub stub(String token) {
		Metadata headers = new Metadata();
		headers.put(Metadata.Key.of("Authorization", Metadata.ASCII_STRING_MARSHALLER), "Bearer " + token);
		return NotificationSenderGrpc.newBlockingStub(channel)
				.withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers));
	}

	private static MockHttpServletRequestBuilder as(UUID userId, MockHttpServletRequestBuilder request) {
		return request.header("Authorization", "Bearer " + token(userId));
	}
}
