package com.example.circleup;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.jayway.jsonpath.JsonPath;

class GroupApiTest extends IntegrationTest {

	private final UUID owner = UUID.randomUUID();
	private final UUID member = UUID.randomUUID();

	@Test
	void creatorBecomesOwnerAndFirstMember() throws Exception {
		String id = createGroup();

		mockMvc.perform(as(member, get("/groups/" + id)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.groupName").value("Hikers"))
				.andExpect(jsonPath("$.groupOwnerId").value(owner.toString()))
				.andExpect(jsonPath("$.groupMembers", containsInAnyOrder(owner.toString())));
		mockMvc.perform(as(member, get("/groups")))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[?(@.groupId == '" + id + "')].groupMembers.length()").value(1));
	}

	@Test
	void joiningTwiceIsAConflict() throws Exception {
		String id = createGroup();

		mockMvc.perform(as(member, post("/groups/" + id + "/members")))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.groupMembers", containsInAnyOrder(owner.toString(), member.toString())));
		mockMvc.perform(as(member, post("/groups/" + id + "/members"))).andExpect(status().isConflict());
	}

	@Test
	void onlyTheOwnerCanHandOverOrDelete() throws Exception {
		String id = createGroup();
		String body = "{\"newOwnerId\":\"" + member + "\"}";
		MediaType json = MediaType.APPLICATION_JSON;

		mockMvc.perform(as(owner, patch("/groups/" + id + "/owner")).contentType(json).content(body))
				.andExpect(status().isBadRequest());
		mockMvc.perform(as(member, post("/groups/" + id + "/members"))).andExpect(status().isOk());
		mockMvc.perform(as(member, patch("/groups/" + id + "/owner")).contentType(json).content(body))
				.andExpect(status().isForbidden());
		mockMvc.perform(as(owner, patch("/groups/" + id + "/owner")).contentType(json).content(body))
				.andExpect(status().isOk());

		mockMvc.perform(as(owner, delete("/groups/" + id))).andExpect(status().isForbidden());
		mockMvc.perform(as(member, delete("/groups/" + id))).andExpect(status().isNoContent());
		mockMvc.perform(as(member, get("/groups/" + id))).andExpect(status().isNotFound());
	}

	@Test
	void rejectsAGroupWithoutAName() throws Exception {
		mockMvc.perform(as(owner, post("/groups")).contentType(MediaType.APPLICATION_JSON).content("{}"))
				.andExpect(status().isBadRequest());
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

	private String createGroup() throws Exception {
		String response = mockMvc.perform(as(owner, post("/groups"))
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"groupName\":\"Hikers\",\"groupDescription\":\"Weekend walks\"}"))
				.andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString();
		return JsonPath.read(response, "$.groupId");
	}

	private static MockHttpServletRequestBuilder as(UUID userId, MockHttpServletRequestBuilder request) {
		return request.header("Authorization", "Bearer " + token(userId));
	}
}
