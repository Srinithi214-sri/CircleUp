package com.example.circleup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.ResultActions;

import com.example.circleup.service.InviteCleanup;
import com.jayway.jsonpath.JsonPath;

import jakarta.mail.Message;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;

//Personal invites by email and phone, through the real API, with a fake mail sender
class InviteApiTest extends IntegrationTest {

	private static final MediaType JSON = MediaType.APPLICATION_JSON;
	private static final Pattern LINK = Pattern.compile("http://app\\.test/invite/([A-Za-z0-9_-]{20,})");

	private final UUID owner = UUID.randomUUID();
	private final UUID member = UUID.randomUUID();
	private final UUID priya = UUID.randomUUID();
	private final UUID stranger = UUID.randomUUID();

	@MockitoBean
	private JavaMailSender mailSender;

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private InviteCleanup inviteCleanup;

	@BeforeEach
	void fakeMail() {
		//The email limits count across tests, because they share one database
		jdbc.update("delete from invite_emails");
		when(mailSender.createMimeMessage()).thenAnswer(invocation -> new MimeMessage((Session) null));
	}

	// ---------- email ----------

	@Test
	void anEmailInviteIsSentAndOnlyWorksForThatAccount() throws Exception {
		String groupId = createGroup("Hikers");

		invite(owner, groupId, "{\"email\":\"  Priya@Example.com \"}")
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.channel").value("EMAIL"))
				.andExpect(jsonPath("$.recipient").value("priya@example.com"))
				.andExpect(jsonPath("$.invitedByName").value(nameOf(owner)))
				.andExpect(jsonPath("$.expired").value(false))
				//The inviter never sees the link of an email invite
				.andExpect(jsonPath("$.link").doesNotExist());

		MimeMessage email = sentEmail();
		assertThat(email.getRecipients(Message.RecipientType.TO)[0].toString()).isEqualTo("priya@example.com");
		assertThat(email.getFrom()[0].toString()).contains("circleup.test@example.com").contains("CircleUp");
		assertThat(email.getSubject()).isEqualTo(nameOf(owner) + " invited you to Hikers on CircleUp");
		String token = tokenIn(textOf(email));

		//Someone else with the link is turned away, and told which address it was for
		accept(tokenWithEmail(stranger, "someone@else.com"), token)
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.reason").value("WRONG_ACCOUNT"))
				.andExpect(jsonPath("$.sentTo").value("pr***@example.com"));
		//The right account joins; capital letters in the address don't matter
		accept(tokenWithEmail(priya, "PRIYA@example.com"), token)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.groupId").value(groupId))
				.andExpect(jsonPath("$.members[?(@.userId == '" + priya + "')].role").value(contains("MEMBER")));
		//Opening it again (a reload, a double click) just shows the circle
		accept(tokenWithEmail(priya, "priya@example.com"), token).andExpect(status().isOk());
		//Nobody else can use it now
		accept(tokenWithEmail(stranger, "priya@example.com"), token)
				.andExpect(status().isGone())
				.andExpect(jsonPath("$.reason").value("USED"));
	}

	@Test
	void ifTheEmailCannotBeSentTheInviteIsNotKept() throws Exception {
		String groupId = createGroup("Hikers");
		doThrow(new MailSendException("Gmail said no")).when(mailSender).send(any(MimeMessage.class));

		invite(owner, groupId, "{\"email\":\"priya@example.com\"}")
				.andExpect(status().isBadGateway())
				.andExpect(jsonPath("$.detail").value(
						"The invite email to priya@example.com couldn't be sent. Check the address and try again."));
		mockMvc.perform(as(owner, get("/groups/" + groupId + "/invites"))).andExpect(jsonPath("$", hasSize(0)));
	}

	// ---------- phone ----------

	@Test
	void aPhoneInviteGivesTheLinkToTheInviterAndWorksOnceForAnyone() throws Exception {
		String groupId = createGroup("Hikers");

		String response = invite(owner, groupId, "{\"phone\":\"+91 98765-43210\"}")
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.channel").value("PHONE"))
				.andExpect(jsonPath("$.recipient").value("+919876543210"))
				.andReturn().getResponse().getContentAsString();
		String token = tokenIn(JsonPath.read(response, "$.link"));
		//group-service sends nothing itself: the inviter sends the link from their phone
		verify(mailSender, never()).send(any(MimeMessage.class));

		accept(tokenWithEmail(priya, "whoever@example.com"), token).andExpect(status().isOk());
		accept(tokenWithEmail(stranger, "another@example.com"), token)
				.andExpect(status().isGone())
				.andExpect(jsonPath("$.reason").value("USED"));
	}

	@Test
	void whenSeveralPeopleOpenTheSameLinkAtOnceOnlyOneJoins() throws Exception {
		String groupId = createGroup("Hikers");
		String token = tokenIn(JsonPath.read(invite(owner, groupId, "{\"phone\":\"+919876543210\"}")
				.andReturn().getResponse().getContentAsString(), "$.link"));

		int people = 3; //the group has room for all of them, so only the invite can stop them
		CyclicBarrier together = new CyclicBarrier(people);
		List<Future<Integer>> answers = new ArrayList<>();
		try (ExecutorService pool = Executors.newFixedThreadPool(people)) {
			for (int i = 0; i < people; i++) {
				String person = token(UUID.randomUUID());
				answers.add(pool.submit(() -> {
					together.await();
					return accept(person, token).andReturn().getResponse().getStatus();
				}));
			}
		}

		List<Integer> statuses = new ArrayList<>();
		for (Future<Integer> answer : answers) {
			statuses.add(answer.get());
		}
		assertThat(statuses).containsExactlyInAnyOrder(200, 410, 410);
	}

	@Test
	void invalidRequestsAreRefused() throws Exception {
		String groupId = createGroup("Hikers");

		invite(owner, groupId, "{}").andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.detail").value("Give an email address or a phone number, not both."));
		invite(owner, groupId, "{\"email\":\"a@b.com\",\"phone\":\"+919876543210\"}").andExpect(status().isBadRequest());
		invite(owner, groupId, "{\"phone\":\"98765 43210\"}").andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.detail").value("Enter the phone number with its country code, like +91 98765 43210."));
		invite(owner, groupId, "{\"email\":\"not-an-email\"}").andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.errors.email").exists());
	}

	// ---------- who may invite, list and cancel ----------

	@Test
	void onlyTheOwnerAndAdminsCanInviteSeeAndCancel() throws Exception {
		String groupId = createGroup("Hikers");
		join(member, groupId);

		invite(member, groupId, "{\"phone\":\"+919876543210\"}").andExpect(status().isForbidden());
		invite(stranger, groupId, "{\"phone\":\"+919876543210\"}").andExpect(status().isNotFound());
		mockMvc.perform(as(member, get("/groups/" + groupId + "/invites"))).andExpect(status().isForbidden());

		String inviteId = JsonPath.read(invite(owner, groupId, "{\"phone\":\"+919876543210\"}")
				.andReturn().getResponse().getContentAsString(), "$.inviteId");
		mockMvc.perform(as(member, delete("/groups/" + groupId + "/invites/" + inviteId)))
				.andExpect(status().isForbidden());
	}

	@Test
	void openInvitesCanBeListedAndCancelled() throws Exception {
		String groupId = createGroup("Hikers");
		String phone = invite(owner, groupId, "{\"phone\":\"+919876543210\"}").andReturn().getResponse().getContentAsString();
		invite(owner, groupId, "{\"email\":\"priya@example.com\"}").andExpect(status().isCreated());

		mockMvc.perform(as(owner, get("/groups/" + groupId + "/invites")))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[*].recipient", contains("priya@example.com", "+919876543210")))
				.andExpect(jsonPath("$[0].link").doesNotExist());

		mockMvc.perform(as(owner, delete("/groups/" + groupId + "/invites/" + JsonPath.read(phone, "$.inviteId"))))
				.andExpect(status().isNoContent());
		accept(token(priya), tokenIn(JsonPath.read(phone, "$.link")))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.reason").value("NOT_FOUND"));
		mockMvc.perform(as(owner, get("/groups/" + groupId + "/invites")))
				.andExpect(jsonPath("$[*].recipient", contains("priya@example.com")));
	}

	@Test
	void invitingSomeoneAgainReplacesTheirOldLink() throws Exception {
		String groupId = createGroup("Hikers");
		String first = tokenIn(JsonPath.read(invite(owner, groupId, "{\"phone\":\"+919876543210\"}")
				.andReturn().getResponse().getContentAsString(), "$.link"));
		String second = tokenIn(JsonPath.read(invite(owner, groupId, "{\"phone\":\"+91 98765 43210\"}")
				.andReturn().getResponse().getContentAsString(), "$.link"));

		mockMvc.perform(as(owner, get("/groups/" + groupId + "/invites"))).andExpect(jsonPath("$", hasSize(1)));
		accept(token(priya), first).andExpect(status().isNotFound());
		accept(token(priya), second).andExpect(status().isOk());
	}

	@Test
	void anOldEmailInviteKeepsWorkingWhenItsReplacementCannotBeSent() throws Exception {
		String groupId = createGroup("Hikers");
		invite(owner, groupId, "{\"email\":\"asha@example.com\"}").andExpect(status().isCreated());
		String first = tokenIn(textOf(sentEmail()));

		doThrow(new MailSendException("Gmail said no")).when(mailSender).send(any(MimeMessage.class));
		invite(owner, groupId, "{\"email\":\"asha@example.com\"}").andExpect(status().isBadGateway());

		accept(tokenWithEmail(priya, "asha@example.com"), first).andExpect(status().isOk());
	}

	@Test
	void aRemovedOrDemotedAdminsLinksStopWorking() throws Exception {
		String groupId = createGroup("Hikers");
		for (boolean removed : new boolean[] {true, false}) {
			UUID admin = UUID.randomUUID();
			join(admin, groupId);
			setRole(admin, groupId, "ADMIN");
			String token = tokenIn(JsonPath.read(invite(admin, groupId, "{\"phone\":\"+919876500000\"}")
					.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.link"));

			if (removed) {
				mockMvc.perform(as(owner, delete("/groups/" + groupId + "/members/" + admin)))
						.andExpect(status().isNoContent());
			} else {
				setRole(admin, groupId, "MEMBER");
			}
			accept(token(admin), token).andExpect(status().isNotFound());
		}
	}

	// ---------- limits and cleaning up ----------

	@Test
	void invitingAndCancellingOverAndOverCannotSendEndlessEmails() throws Exception {
		//application-test.properties allows 2 emails a day to one address, and 3 a day from one person
		String groupId = createGroup("Hikers");
		for (int i = 0; i < 2; i++) {
			String id = JsonPath.read(invite(owner, groupId, "{\"email\":\"ravi@example.com\"}")
					.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.inviteId");
			mockMvc.perform(as(owner, delete("/groups/" + groupId + "/invites/" + id))).andExpect(status().isNoContent());
		}
		invite(owner, groupId, "{\"email\":\"ravi@example.com\"}").andExpect(status().isTooManyRequests());
		invite(owner, groupId, "{\"email\":\"mira@example.com\"}").andExpect(status().isCreated());
		invite(owner, groupId, "{\"email\":\"dev@example.com\"}").andExpect(status().isTooManyRequests());
		//Phone invites send no email, so they still work
		invite(owner, groupId, "{\"phone\":\"+919876543210\"}").andExpect(status().isCreated());
	}

	@Test
	void oldInvitesAreDeletedAndCurrentOnesKept() throws Exception {
		String groupId = createGroup("Hikers");
		invite(owner, groupId, "{\"phone\":\"+919876543210\"}").andExpect(status().isCreated());
		jdbc.update("update group_invites set expires_at = ? where group_id = ?::uuid",
				Timestamp.from(Instant.now().minusSeconds(31 * 24 * 3600)), groupId);
		invite(owner, groupId, "{\"phone\":\"+919876543211\"}").andExpect(status().isCreated());

		inviteCleanup.deleteOld();

		mockMvc.perform(as(owner, get("/groups/" + groupId + "/invites")))
				.andExpect(jsonPath("$[*].recipient", contains("+919876543211")));
	}

	// ---------- links that cannot be used ----------

	@Test
	void expiredAndMadeUpLinksAreRefused() throws Exception {
		String groupId = createGroup("Hikers");
		String token = tokenIn(JsonPath.read(invite(owner, groupId, "{\"phone\":\"+919876543210\"}")
				.andReturn().getResponse().getContentAsString(), "$.link"));
		jdbc.update("update group_invites set expires_at = ?", Timestamp.from(Instant.now().minusSeconds(1)));

		accept(token(priya), token).andExpect(status().isGone()).andExpect(jsonPath("$.reason").value("EXPIRED"));
		mockMvc.perform(as(owner, get("/groups/" + groupId + "/invites"))).andExpect(jsonPath("$[0].expired").value(true));
		accept(token(priya), "made-up-but-long-enough-token").andExpect(status().isNotFound());
		accept(token(priya), "short").andExpect(status().isNotFound());
	}

	@Test
	void aFullCircleCannotBeJoinedWithAnInvite() throws Exception {
		//application-test.properties sets the limit to 4: the owner and 3 more
		String groupId = createGroup("Hikers");
		for (int i = 0; i < 3; i++) {
			join(UUID.randomUUID(), groupId);
		}
		String token = tokenIn(JsonPath.read(invite(owner, groupId, "{\"phone\":\"+919876543210\"}")
				.andReturn().getResponse().getContentAsString(), "$.link"));

		accept(token(priya), token).andExpect(status().isConflict());
	}

	@Test
	void deletingACircleDeletesItsInvites() throws Exception {
		String groupId = createGroup("Hikers");
		String token = tokenIn(JsonPath.read(invite(owner, groupId, "{\"phone\":\"+919876543210\"}")
				.andReturn().getResponse().getContentAsString(), "$.link"));

		mockMvc.perform(as(owner, delete("/groups/" + groupId))).andExpect(status().isNoContent());
		accept(token(priya), token).andExpect(status().isNotFound());
	}

	// ---------- helpers ----------

	private MimeMessage sentEmail() throws Exception {
		ArgumentCaptor<MimeMessage> sent = ArgumentCaptor.forClass(MimeMessage.class);
		verify(mailSender).send(sent.capture());
		MimeMessage email = sent.getValue();
		//A real send fills in each part's Content-Type header; the fake sender doesn't, so do it here
		email.saveChanges();
		return email;
	}

	//The plain-text part of the email
	private static String textOf(Part part) throws Exception {
		if (part.isMimeType("text/plain")) {
			return (String) part.getContent();
		}
		if (part.getContent() instanceof Multipart multipart) {
			for (int i = 0; i < multipart.getCount(); i++) {
				String text = textOf(multipart.getBodyPart(i));
				if (text != null) {
					return text;
				}
			}
		}
		return null;
	}

	private static String tokenIn(String text) {
		Matcher matcher = LINK.matcher(text);
		assertThat(matcher.find()).as("a link in: " + text).isTrue();
		return matcher.group(1);
	}

	private ResultActions invite(UUID user, String groupId, String body) throws Exception {
		return mockMvc.perform(as(user, post("/groups/" + groupId + "/invites")).contentType(JSON).content(body));
	}

	private ResultActions accept(String token, String inviteToken) throws Exception {
		return mockMvc.perform(post("/groups/invites/" + inviteToken + "/accept")
				.header("Authorization", "Bearer " + token));
	}

	private String createGroup(String name) throws Exception {
		return JsonPath.read(mockMvc.perform(as(owner, post("/groups")).contentType(JSON)
						.content("{\"groupName\":\"" + name + "\"}"))
				.andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString(), "$.groupId");
	}

	private void setRole(UUID user, String groupId, String role) throws Exception {
		mockMvc.perform(as(owner, patch("/groups/" + groupId + "/members/" + user)).contentType(JSON)
				.content("{\"role\":\"" + role + "\"}")).andExpect(status().isOk());
	}

	private void join(UUID user, String groupId) throws Exception {
		String link = JsonPath.read(invite(owner, groupId, "{\"phone\":\"+919876543210\"}")
				.andExpect(status().isCreated())
				.andReturn().getResponse().getContentAsString(), "$.link");
		accept(token(user), tokenIn(link)).andExpect(status().isOk());
	}

	private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder as(
			UUID userId, org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request) {
		return request.header("Authorization", "Bearer " + token(userId));
	}
}
