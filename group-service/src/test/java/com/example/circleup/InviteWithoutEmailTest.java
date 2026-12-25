package com.example.circleup;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;

import com.jayway.jsonpath.JsonPath;

//A server with no Gmail account set (MAIL_USERNAME empty): email invites say so, phone invites still work
@TestPropertySource(properties = "spring.mail.username=")
class InviteWithoutEmailTest extends IntegrationTest {

	private final UUID owner = UUID.randomUUID();

	@Test
	void emailInvitesAnswer503AndPhoneInvitesStillWork() throws Exception {
		String groupId = JsonPath.read(mockMvc.perform(post("/groups")
						.header("Authorization", "Bearer " + token(owner))
						.contentType(MediaType.APPLICATION_JSON).content("{\"groupName\":\"Hikers\"}"))
				.andReturn().getResponse().getContentAsString(), "$.groupId");

		mockMvc.perform(post("/groups/" + groupId + "/invites").header("Authorization", "Bearer " + token(owner))
						.contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"priya@example.com\"}"))
				.andExpect(status().isServiceUnavailable())
				.andExpect(jsonPath("$.detail").value(
						"Email invites aren't set up on this server. Invite by phone, or share the circle's code."));
		mockMvc.perform(post("/groups/" + groupId + "/invites").header("Authorization", "Bearer " + token(owner))
						.contentType(MediaType.APPLICATION_JSON).content("{\"phone\":\"+919876543210\"}"))
				.andExpect(status().isCreated());
	}
}
