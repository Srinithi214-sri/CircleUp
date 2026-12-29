package com.example.circleup;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.example.circleup.events.GroupEventPublisher;
import com.jayway.jsonpath.JsonPath;

class GroupApiTest extends IntegrationTest {

	private static final MediaType JSON = MediaType.APPLICATION_JSON;

	private final UUID owner = UUID.randomUUID();
	private final UUID member = UUID.randomUUID();

	@Test
	void creatorBecomesOwnerAndFirstMember() throws Exception {
		String id = createGroup("Hikers");

		mockMvc.perform(as(owner, get("/groups/" + id)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.groupName").value("Hikers"))
				.andExpect(jsonPath("$.groupOwnerId").value(owner.toString()))
				.andExpect(jsonPath("$.memberCount").value(1))
				.andExpect(jsonPath("$.members[0].userId").value(owner.toString()))
				.andExpect(jsonPath("$.members[0].name").value(nameOf(owner)))
				.andExpect(jsonPath("$.members[0].role").value("OWNER"))
				//The invite code is not part of the group: only owners and admins may see it
				.andExpect(jsonPath("$.inviteCode").doesNotExist());
	}

	@Test
	void joiningNeedsTheInviteCode() throws Exception {
		String id = createGroup("Hikers");
		String code = inviteCode(owner, id);

		join(member, "WRONGCODE1").andExpect(status().isNotFound());
		//Codes are not case-sensitive, so people can type them however they like
		join(member, code.toLowerCase())
				.andExpect(status().isOk())
				.andExpect(jsonPath(roleOf(member)).value(contains("MEMBER")))
				.andExpect(jsonPath("$.members[?(@.userId == '" + member + "')].name").value(contains(nameOf(member))));
		join(member, code).andExpect(status().isConflict());
	}

	@Test
	void onlyMembersCanSeeAGroup() throws Exception {
		String id = createGroup("Hikers");

		//Other tests' groups are in the same database too, so this also checks they are not listed
		mockMvc.perform(as(owner, get("/groups")))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.items[*].groupId", contains(id)))
				.andExpect(jsonPath("$.items[0].myRole").value("OWNER"))
				.andExpect(jsonPath("$.items[0].memberCount").value(1))
				.andExpect(jsonPath("$.totalItems").value(1));
		mockMvc.perform(as(member, get("/groups"))).andExpect(jsonPath("$.items", hasSize(0)));
		mockMvc.perform(as(member, get("/groups/" + id))).andExpect(status().isNotFound());
		mockMvc.perform(as(member, get("/groups/" + id + "/invite"))).andExpect(status().isNotFound());

		join(member, inviteCode(owner, id)).andExpect(status().isOk());
		mockMvc.perform(as(member, get("/groups/" + id))).andExpect(status().isOk());
		mockMvc.perform(as(member, get("/groups")))
				.andExpect(jsonPath("$.items[*].groupId", contains(id)))
				.andExpect(jsonPath("$.items[0].myRole").value("MEMBER"))
				.andExpect(jsonPath("$.items[0].memberCount").value(2));
	}

	@Test
	void listsGroupsOnePageAtATime() throws Exception {
		String b = createGroup("B");
		String a = createGroup("A");
		String c = createGroup("C");

		//Sorted by name
		mockMvc.perform(as(owner, get("/groups?size=2")))
				.andExpect(jsonPath("$.items[*].groupId", contains(a, b)))
				.andExpect(jsonPath("$.page").value(0))
				.andExpect(jsonPath("$.totalItems").value(3))
				.andExpect(jsonPath("$.totalPages").value(2));
		mockMvc.perform(as(owner, get("/groups?size=2&page=1")))
				.andExpect(jsonPath("$.items[*].groupId", contains(c)));

		mockMvc.perform(as(owner, get("/groups?size=0"))).andExpect(status().isBadRequest());
		mockMvc.perform(as(owner, get("/groups?size=51"))).andExpect(status().isBadRequest());
		mockMvc.perform(as(owner, get("/groups?page=-1"))).andExpect(status().isBadRequest());
	}

	@Test
	void adminsCanEditAndManageInvitesButNotDelete() throws Exception {
		String id = createGroup("Hikers");
		String oldCode = inviteCode(owner, id);
		join(member, oldCode).andExpect(status().isOk());

		//A normal member cannot do any of this
		mockMvc.perform(as(member, patch("/groups/" + id)).contentType(JSON).content("{\"groupName\":\"Mine\"}"))
				.andExpect(status().isForbidden());
		mockMvc.perform(as(member, get("/groups/" + id + "/invite"))).andExpect(status().isForbidden());

		changeRole(owner, id, member, "ADMIN").andExpect(status().isOk())
				.andExpect(jsonPath(roleOf(member)).value(contains("ADMIN")));

		mockMvc.perform(as(member, patch("/groups/" + id)).contentType(JSON)
						.content("{\"groupName\":\"Weekend hikers\",\"groupDescription\":\"\"}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.groupName").value("Weekend hikers"))
				.andExpect(jsonPath("$.groupDescription").doesNotExist());
		mockMvc.perform(as(member, patch("/groups/" + id)).contentType(JSON).content("{\"groupName\":\"  \"}"))
				.andExpect(status().isBadRequest());

		//A new code replaces the old one
		String newCode = JsonPath.read(mockMvc.perform(as(member, post("/groups/" + id + "/invite")))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.inviteCode", not(oldCode)))
				.andReturn().getResponse().getContentAsString(), "$.inviteCode");
		join(UUID.randomUUID(), oldCode).andExpect(status().isNotFound());
		join(UUID.randomUUID(), newCode).andExpect(status().isOk());

		//Only the owner can delete or change roles, and nobody becomes owner this way
		mockMvc.perform(as(member, delete("/groups/" + id))).andExpect(status().isForbidden());
		changeRole(member, id, member, "MEMBER").andExpect(status().isForbidden());
		changeRole(owner, id, member, "OWNER").andExpect(status().isBadRequest());
		changeRole(owner, id, owner, "MEMBER").andExpect(status().isBadRequest());
		changeRole(owner, id, member, "BOSS").andExpect(status().isBadRequest());
	}

	@Test
	void membersCanLeaveButTheOwnerCannot() throws Exception {
		String id = createGroup("Hikers");
		join(member, inviteCode(owner, id)).andExpect(status().isOk());

		mockMvc.perform(as(owner, delete("/groups/" + id + "/members/" + owner)))
				.andExpect(status().isConflict());
		//Joining is told to the other services; the refused removal is not
		verify(eventBus).publish(eq(GroupEventPublisher.STREAM),
				argThat(event -> "MEMBER_ADDED".equals(event.get("type")) && member.toString().equals(event.get("userId"))));
		verifyNoMoreInteractions(eventBus);

		mockMvc.perform(as(member, delete("/groups/" + id + "/members/" + member)))
				.andExpect(status().isNoContent());
		mockMvc.perform(as(member, get("/groups/" + id))).andExpect(status().isNotFound());
		//The other services are told, so the member's open pages can drop the group
		verify(eventBus).publish(eq(GroupEventPublisher.STREAM),
				argThat(event -> "MEMBER_REMOVED".equals(event.get("type")) && id.equals(event.get("groupId"))
						&& member.toString().equals(event.get("userId")) && event.get("removedBy").isEmpty()));
		mockMvc.perform(as(member, delete("/groups/" + id + "/members/" + member)))
				.andExpect(status().isNotFound());
	}

	@Test
	void adminsCanRemoveMembersButNotOtherAdmins() throws Exception {
		String id = createGroup("Hikers");
		String code = inviteCode(owner, id);
		UUID admin = UUID.randomUUID();
		UUID other = UUID.randomUUID();
		join(admin, code).andExpect(status().isOk());
		join(member, code).andExpect(status().isOk());
		join(other, code).andExpect(status().isOk());
		changeRole(owner, id, admin, "ADMIN").andExpect(status().isOk());

		mockMvc.perform(as(member, delete("/groups/" + id + "/members/" + other)))
				.andExpect(status().isForbidden());
		mockMvc.perform(as(admin, delete("/groups/" + id + "/members/" + other)))
				.andExpect(status().isNoContent());
		verify(eventBus).publish(eq(GroupEventPublisher.STREAM),
				argThat(event -> "MEMBER_REMOVED".equals(event.get("type")) && id.equals(event.get("groupId"))
						&& other.toString().equals(event.get("userId")) && !event.get("removedBy").isEmpty()));
		mockMvc.perform(as(admin, delete("/groups/" + id + "/members/" + owner)))
				.andExpect(status().isConflict());

		changeRole(owner, id, member, "ADMIN").andExpect(status().isOk());
		mockMvc.perform(as(admin, delete("/groups/" + id + "/members/" + member)))
				.andExpect(status().isForbidden());
		mockMvc.perform(as(owner, delete("/groups/" + id + "/members/" + admin)))
				.andExpect(status().isNoContent());

		mockMvc.perform(as(owner, get("/groups/" + id)))
				.andExpect(jsonPath("$.members[*].userId", contains(owner.toString(), member.toString())));
	}

	@Test
	void onlyTheOwnerCanHandOverOrDelete() throws Exception {
		String id = createGroup("Hikers");
		String body = "{\"newOwnerId\":\"" + member + "\"}";

		mockMvc.perform(as(owner, patch("/groups/" + id + "/owner")).contentType(JSON).content(body))
				.andExpect(status().isBadRequest());
		join(member, inviteCode(owner, id)).andExpect(status().isOk());
		mockMvc.perform(as(member, patch("/groups/" + id + "/owner")).contentType(JSON).content(body))
				.andExpect(status().isForbidden());
		mockMvc.perform(as(owner, patch("/groups/" + id + "/owner")).contentType(JSON).content("{}"))
				.andExpect(status().isBadRequest());
		mockMvc.perform(as(owner, patch("/groups/" + id + "/owner")).contentType(JSON).content(body))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.groupOwnerId").value(member.toString()))
				.andExpect(jsonPath(roleOf(member)).value(contains("OWNER")))
				.andExpect(jsonPath(roleOf(owner)).value(contains("MEMBER")));

		mockMvc.perform(as(owner, delete("/groups/" + id))).andExpect(status().isForbidden());
		verify(eventBus, never()).publish(any(), argThat(event -> "GROUP_DELETED".equals(event.get("type"))));

		mockMvc.perform(as(member, delete("/groups/" + id))).andExpect(status().isNoContent());
		mockMvc.perform(as(member, get("/groups/" + id))).andExpect(status().isNotFound());
		//The other services are told
		verify(eventBus).publish(eq(GroupEventPublisher.STREAM), 
				argThat(event -> "GROUP_DELETED".equals(event.get("type")) && id.equals(event.get("groupId"))
						&& "Hikers".equals(event.get("groupName")) && member.toString().equals(event.get("actorId"))
						&& Set.of(event.get("members").split(",")).equals(Set.of(owner.toString(), member.toString()))));
	}

	@Test
	void tellsTheOtherServicesAboutNamesAndRoles() throws Exception {
		String id = createGroup("Hikers");
		join(member, inviteCode(owner, id)).andExpect(status().isOk());
		clearInvocations(eventBus);

		//Not changes: the same name, only a description, and the role they already have
		for (String body : List.of("{\"groupName\":\" Hikers \"}", "{\"groupDescription\":\"Hills\"}")) {
			mockMvc.perform(as(owner, patch("/groups/" + id)).contentType(JSON).content(body)).andExpect(status().isOk());
		}
		changeRole(owner, id, member, "MEMBER").andExpect(status().isOk());
		verifyNoInteractions(eventBus);

		mockMvc.perform(as(owner, patch("/groups/" + id)).contentType(JSON).content("{\"groupName\":\"Climbers\"}"))
				.andExpect(status().isOk());
		verify(eventBus).publish(eq(GroupEventPublisher.STREAM),
				argThat(event -> "GROUP_RENAMED".equals(event.get("type")) && "Hikers".equals(event.get("oldName"))
						&& "Climbers".equals(event.get("groupName")) && nameOf(owner).equals(event.get("actorName"))));

		changeRole(owner, id, member, "ADMIN").andExpect(status().isOk());
		mockMvc.perform(as(owner, patch("/groups/" + id + "/owner")).contentType(JSON)
				.content("{\"newOwnerId\":\"" + member + "\"}")).andExpect(status().isOk());
		for (String role : List.of("ADMIN", "OWNER")) {
			verify(eventBus).publish(eq(GroupEventPublisher.STREAM),
					argThat(event -> "ROLE_CHANGED".equals(event.get("type")) && role.equals(event.get("role"))
							&& member.toString().equals(event.get("userId"))
							&& owner.toString().equals(event.get("actorId"))));
		}
	}

	@Test
	void groupsHaveAMemberLimit() throws Exception {
		//application-test.properties sets the limit to 4: the owner and 3 more
		String id = createGroup("Hikers");
		String code = inviteCode(owner, id);
		for (int i = 0; i < 3; i++) {
			join(UUID.randomUUID(), code).andExpect(status().isOk());
		}
		join(member, code)
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.detail").value("Group " + id + " is full (4 members)"));
	}

	@Test
	void errorsUseTheProblemDetailsFormat() throws Exception {
		mockMvc.perform(as(owner, post("/groups")).contentType(JSON).content("{}"))
				.andExpect(status().isBadRequest())
				.andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
				.andExpect(jsonPath("$.status").value(400))
				.andExpect(jsonPath("$.errors.groupName").value("must not be blank"));

		UUID unknown = UUID.randomUUID();
		mockMvc.perform(as(owner, get("/groups/" + unknown)))
				.andExpect(status().isNotFound())
				.andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
				.andExpect(jsonPath("$.title").value("Not Found"))
				.andExpect(jsonPath("$.detail").value("Group not found: " + unknown));
	}

	@Test
	void rejectsRequestsWithoutAValidToken() throws Exception {
		mockMvc.perform(get("/groups")).andExpect(status().isUnauthorized());
		//the old way of saying who you are no longer works
		mockMvc.perform(get("/groups").header("User-Id", owner)).andExpect(status().isUnauthorized());
		expectUnauthorized(token(null));
		expectUnauthorized(token("not-a-uuid"));
		expectUnauthorized(token(owner, Instant.now().minusSeconds(3600)));
		expectUnauthorized(token(owner, Instant.now().plusSeconds(60), newKeyPair().getPrivate()));
	}

	private void expectUnauthorized(String token) throws Exception {
		mockMvc.perform(get("/groups").header("Authorization", "Bearer " + token))
				.andExpect(status().isUnauthorized());
	}

	private String createGroup(String name) throws Exception {
		String response = mockMvc.perform(as(owner, post("/groups"))
						.contentType(JSON)
						.content("{\"groupName\":\"" + name + "\",\"groupDescription\":\"Weekend walks\"}"))
				.andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();
		return JsonPath.read(response, "$.groupId");
	}

	private String inviteCode(UUID user, String groupId) throws Exception {
		String response = mockMvc.perform(as(user, get("/groups/" + groupId + "/invite")))
				.andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();
		return JsonPath.read(response, "$.inviteCode");
	}

	private ResultActions join(UUID user, String code) throws Exception {
		return mockMvc.perform(as(user, post("/groups/join")).contentType(JSON)
				.content("{\"inviteCode\":\"" + code + "\"}"));
	}

	private ResultActions changeRole(UUID user, String groupId, UUID memberId, String role) throws Exception {
		return mockMvc.perform(as(user, patch("/groups/" + groupId + "/members/" + memberId)).contentType(JSON)
				.content("{\"role\":\"" + role + "\"}"));
	}

	//A JSON path to one member's role in a group response
	private static String roleOf(UUID user) {
		return "$.members[?(@.userId == '" + user + "')].role";
	}

	private static MockHttpServletRequestBuilder as(UUID userId, MockHttpServletRequestBuilder request) {
		return request.header("Authorization", "Bearer " + token(userId));
	}
}
