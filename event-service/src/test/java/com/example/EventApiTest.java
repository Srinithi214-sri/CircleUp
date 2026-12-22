package com.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.example.circleup.grpc.NotificationType;
import com.example.circleup.grpc.SendNotificationRequest;
import com.jayway.jsonpath.JsonPath;

// Membership checks and notifications, over real gRPC calls to FakeServices
class EventApiTest extends IntegrationTest {

    private final UUID asha = UUID.randomUUID();
    private final UUID ravi = UUID.randomUUID();
    private final UUID outsider = UUID.randomUUID();
    private final String ashaToken = token(asha, "Asha");
    private final String raviToken = token(ravi, "Ravi");
    private final String outsiderToken = token(outsider, "Olu");

    // Asha and Ravi are in group A; only Ravi is in group B
    private final String groupA = UUID.randomUUID().toString();
    private final String groupB = UUID.randomUUID().toString();

    @BeforeEach
    void setUpGroups() {
        FAKE.groups.put(groupA, Set.of(asha, ravi));
        FAKE.groups.put(groupB, Set.of(ravi));
    }

    @Test
    void membersCanCreateAnEventAndTheGroupIsNotified() throws Exception {
        String eventId = create(ashaToken, groupA, "Beach day");

        assertThat(FAKE.sentNotifications).hasSize(1);
        SendNotificationRequest sent = FAKE.sentNotifications.get(0);
        assertThat(sent.getGroupId()).isEqualTo(groupA);
        assertThat(sent.getType()).isEqualTo(NotificationType.EVENT);
        assertThat(sent.getMessage()).isEqualTo("Asha created an event: Beach day");
        assertThat(sent.getReferenceId()).isEqualTo(eventId);
        // Asha's own token goes with the calls, so notification-service knows she is the sender
        assertThat(FAKE.lastAuthorization).isEqualTo("Bearer " + ashaToken);
    }

    @Test
    void nonMembersCannotCreateAnEvent() throws Exception {
        mockMvc.perform(as(outsiderToken, createRequest(groupA, "Party")))
                .andExpect(status().isForbidden());

        mockMvc.perform(as(ashaToken, get("/events").param("groupId", groupA)))
                .andExpect(jsonPath("$.length()").value(0));
        assertThat(FAKE.sentNotifications).isEmpty();
    }

    @Test
    void onlyMembersCanListAGroupsEvents() throws Exception {
        create(ashaToken, groupA, "Beach day");
        create(raviToken, groupA, "Movie night");
        create(raviToken, groupB, "Hike");

        // Only group A's events, not group B's
        mockMvc.perform(as(ashaToken, get("/events").param("groupId", groupA)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
        mockMvc.perform(as(ashaToken, get("/events").param("groupId", groupB)))
                .andExpect(status().isForbidden());
        // Listing every group's events is no longer possible
        mockMvc.perform(as(ashaToken, get("/events")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void nonMembersCannotReadChangeOrDeleteAnEvent() throws Exception {
        String eventId = create(ashaToken, groupA, "Beach day");
        String path = "/events/" + eventId;

        mockMvc.perform(as(outsiderToken, get(path))).andExpect(status().isForbidden());
        mockMvc.perform(as(outsiderToken, put(path).contentType(MediaType.APPLICATION_JSON)
                .content(json(groupA, "Hijacked")))).andExpect(status().isForbidden());
        mockMvc.perform(as(outsiderToken, delete(path))).andExpect(status().isForbidden());

        // Any member of the group can, not only the one who created it
        mockMvc.perform(as(raviToken, get(path)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Beach day"));
        mockMvc.perform(as(raviToken, delete(path))).andExpect(status().isNoContent());
        mockMvc.perform(as(raviToken, get(path))).andExpect(status().isNotFound());
    }

    @Test
    void movingAnEventNeedsMembershipOfTheNewGroupToo() throws Exception {
        String eventId = create(ashaToken, groupA, "Beach day");

        // Asha is not in group B
        mockMvc.perform(as(ashaToken, put("/events/" + eventId).contentType(MediaType.APPLICATION_JSON)
                .content(json(groupB, "Beach day")))).andExpect(status().isForbidden());
        // Ravi is in both
        mockMvc.perform(as(raviToken, put("/events/" + eventId).contentType(MediaType.APPLICATION_JSON)
                .content(json(groupB, "Beach day"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.groupId").value(groupB));
    }

    @Test
    void refusesWhenGroupServiceCannotBeAsked() throws Exception {
        FAKE.groupServiceDown = true;

        mockMvc.perform(as(ashaToken, createRequest(groupA, "Beach day")))
                .andExpect(status().isServiceUnavailable());
    }

    @Test
    void stillSavesTheEventWhenNotificationsFail() throws Exception {
        FAKE.notificationServiceDown = true;

        create(ashaToken, groupA, "Beach day");

        mockMvc.perform(as(ashaToken, get("/events").param("groupId", groupA)))
                .andExpect(jsonPath("$.length()").value(1));
    }

    @Test
    void rejectsTokensWithoutAUserId() throws Exception {
        mockMvc.perform(as(token(null, "Nobody"), get("/events").param("groupId", groupA)))
                .andExpect(status().isUnauthorized());
    }

    private String create(String token, String groupId, String title) throws Exception {
        String body = mockMvc.perform(as(token, createRequest(groupId, title)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.eventId");
    }

    private static MockHttpServletRequestBuilder createRequest(String groupId, String title) {
        return post("/events").contentType(MediaType.APPLICATION_JSON).content(json(groupId, title));
    }

    private static String json(String groupId, String title) {
        return """
                {"groupId": "%s", "title": "%s", "place": "Baga", "eventTime": "2027-01-10T10:00:00"}
                """.formatted(groupId, title);
    }
}
