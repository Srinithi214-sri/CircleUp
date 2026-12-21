package com.example.circleup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.grpc.test.autoconfigure.LocalGrpcServerPort;

import com.example.circleup.grpc.GetMembersRequest;
import com.example.circleup.grpc.GroupMembershipGrpc;
import com.example.circleup.grpc.IsMemberRequest;
import com.example.circleup.model.GroupRole;
import com.example.circleup.model.Groups;
import com.example.circleup.repository.GroupRepository;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Metadata;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.MetadataUtils;

//Calls the real gRPC server the way another service does
class GroupMembershipTest extends IntegrationTest {

	private final UUID owner = UUID.randomUUID();
	private final UUID member = UUID.randomUUID();

	@LocalGrpcServerPort
	private int grpcPort;

	@Autowired
	private GroupRepository groupRepository;

	private ManagedChannel channel;
	private String groupId;

	@BeforeEach
	void setUp() {
		channel = ManagedChannelBuilder.forAddress("localhost", grpcPort).usePlaintext().build();
		Groups group = new Groups();
		group.setGroupName("Hikers");
		group.setInviteCode(UUID.randomUUID().toString().substring(0, 16));
		group.addMember(owner, "Owner", GroupRole.OWNER);
		group.addMember(member, "Member", GroupRole.MEMBER);
		group.setCreatedAt(LocalDate.now());
		groupId = groupRepository.save(group).getGroupId().toString();
	}

	@AfterEach
	void tearDown() {
		channel.shutdownNow();
	}

	@Test
	void saysWhoIsAMember() {
		assertThat(isMember(groupId, member.toString())).isTrue();
		assertThat(isMember(groupId, UUID.randomUUID().toString())).isFalse();
		assertThat(isMember(UUID.randomUUID().toString(), member.toString())).isFalse();
	}

	@Test
	void listsTheMembers() {
		assertThat(stub(token(member)).getMembers(membersOf(groupId)).getUserIdsList())
				.containsExactlyInAnyOrder(owner.toString(), member.toString());
	}

	@Test
	void reportsUnknownGroupsAndBadIds() {
		expectStatus(Status.Code.NOT_FOUND,
				() -> stub(token(member)).getMembers(membersOf(UUID.randomUUID().toString())));
		expectStatus(Status.Code.INVALID_ARGUMENT, () -> stub(token(member)).getMembers(membersOf("abc")));
	}

	@Test
	void rejectsCallsWithoutAValidToken() {
		expectStatus(Status.Code.UNAUTHENTICATED,
				() -> GroupMembershipGrpc.newBlockingStub(channel).getMembers(membersOf(groupId)));
		expectStatus(Status.Code.UNAUTHENTICATED,
				() -> stub(token("not-a-uuid")).getMembers(membersOf(groupId)));
	}

	private boolean isMember(String group, String user) {
		return stub(token(member))
				.isMember(IsMemberRequest.newBuilder().setGroupId(group).setUserId(user).build()).getMember();
	}

	private static GetMembersRequest membersOf(String group) {
		return GetMembersRequest.newBuilder().setGroupId(group).build();
	}

	private GroupMembershipGrpc.GroupMembershipBlockingStub stub(String token) {
		Metadata headers = new Metadata();
		headers.put(Metadata.Key.of("Authorization", Metadata.ASCII_STRING_MARSHALLER), "Bearer " + token);
		return GroupMembershipGrpc.newBlockingStub(channel)
				.withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers));
	}

	private static void expectStatus(Status.Code expected, Runnable call) {
		assertThatThrownBy(call::run).isInstanceOfSatisfying(StatusRuntimeException.class,
				e -> assertThat(e.getStatus().getCode()).isEqualTo(expected));
	}
}
