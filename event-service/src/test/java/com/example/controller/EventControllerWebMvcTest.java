package com.example.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.config.SecurityConfig;
import com.example.dto.EventResponse;
import com.example.dto.PageResponse;
import com.example.entity.EventStatus;
import com.example.exception.GlobalExceptionHandler;
import com.example.exception.UnauthorizedEventOperationException;
import com.example.exception.UserNotGroupMemberException;
import com.example.service.EventService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(controllers = EventController.class, properties = {
        "JWT_PUBLIC_KEY_PATH=/tmp/unused.pem",
        "DB_PASSWORD=test"
})
@Import({SecurityConfig.class, GlobalExceptionHandler.class})
class EventControllerWebMvcTest {
    @Autowired MockMvc mockMvc;
    @Autowired OAuth2TokenValidator<Jwt> userIdValidator;
    @MockitoBean EventService eventService;
    @MockitoBean JwtDecoder jwtDecoder;

    @Test
    void rejectsUnauthenticatedRequestsWithProblemDetail401() throws Exception {
        mockMvc.perform(get("/events/my-events"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    void userIdValidatorRejectsMissingAndMalformedUserIdClaims() {
        Jwt missing = Jwt.withTokenValue("tok").header("alg", "RS256").claim("sub", "user@example.com").build();
        Jwt malformed = Jwt.withTokenValue("tok").header("alg", "RS256").claim("userId", "not-a-uuid").build();
        Jwt valid = Jwt.withTokenValue("tok").header("alg", "RS256").claim("userId", UUID.randomUUID().toString()).build();

        org.junit.jupiter.api.Assertions.assertTrue(userIdValidator.validate(missing).hasErrors());
        org.junit.jupiter.api.Assertions.assertTrue(userIdValidator.validate(malformed).hasErrors());
        org.junit.jupiter.api.Assertions.assertFalse(userIdValidator.validate(valid).hasErrors());
    }

    @Test
    void createsEventAndReturns201() throws Exception {
        UUID groupId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        Instant start = Instant.now().plus(2, ChronoUnit.DAYS);
        Instant end = start.plus(2, ChronoUnit.HOURS);
        EventResponse created = new EventResponse(UUID.randomUUID(), groupId, userId, "Meetup",
                "Fun", "Hall", start, end, EventStatus.SCHEDULED, Instant.now(), Instant.now());
        when(eventService.createEvent(eq(groupId), any())).thenReturn(created);

        String body = """
                {
                  "title": "Meetup",
                  "description": "Fun",
                  "location": "Hall",
                  "startDateTime": "%s",
                  "endDateTime": "%s"
                }
                """.formatted(start, end);

        mockMvc.perform(post("/groups/{groupId}/events", groupId)
                        .with(jwt().jwt(j -> j.claim("userId", userId.toString())))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.title").value("Meetup"));
    }

    @Test
    void returns400ProblemDetailOnInvalidEventBody() throws Exception {
        UUID groupId = UUID.randomUUID();
        mockMvc.perform(post("/groups/{groupId}/events", groupId)
                        .with(jwt().jwt(j -> j.claim("userId", UUID.randomUUID().toString())))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors.title").exists());
    }

    @Test
    void returns403ProblemDetailWhenNonMemberRequestsGroupEvents() throws Exception {
        UUID groupId = UUID.randomUUID();
        when(eventService.getEventsByGroup(groupId, 0, 20)).thenThrow(new UserNotGroupMemberException(groupId));

        mockMvc.perform(get("/groups/{groupId}/events", groupId)
                        .with(jwt().jwt(j -> j.claim("userId", UUID.randomUUID().toString()))))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("NOT_GROUP_MEMBER"));
    }

    @Test
    void forwardsPaginationParametersForGroupEvents() throws Exception {
        UUID groupId = UUID.randomUUID();
        when(eventService.getEventsByGroup(groupId, 2, 10))
                .thenReturn(new PageResponse<>(List.of(), 2, 10, 0, 0, false));

        mockMvc.perform(get("/groups/{groupId}/events?page=2&size=10", groupId)
                        .with(jwt().jwt(j -> j.claim("userId", UUID.randomUUID().toString()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page").value(2))
                .andExpect(jsonPath("$.data.size").value(10));
    }

    @Test
    void updatesEventViaApiEventsPathForCreatorAndReturns403ForNonCreator() throws Exception {
        UUID eventId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();
        UUID creatorId = UUID.randomUUID();
        UUID otherUserId = UUID.randomUUID();
        Instant start = Instant.now().plus(3, ChronoUnit.DAYS);
        Instant end = start.plus(2, ChronoUnit.HOURS);

        EventResponse updated = new EventResponse(eventId, groupId, creatorId, "Updated Meetup",
                "Notes", "New Hall", start, end, EventStatus.SCHEDULED, Instant.now(), Instant.now(),
                "Asia/Kolkata", null, com.example.entity.RecurrenceRule.NONE, null, List.of(60));
        when(eventService.updateEvent(eq(eventId), any())).thenReturn(updated);

        String body = """
                {
                  "title": "Updated Meetup",
                  "description": "Notes",
                  "location": "New Hall",
                  "startDateTime": "%s",
                  "endDateTime": "%s",
                  "timeZone": "Asia/Kolkata",
                  "reminderOffsetsMinutes": [60]
                }
                """.formatted(start, end);

        mockMvc.perform(put("/api/events/{eventId}", eventId)
                        .with(jwt().jwt(j -> j.claim("userId", creatorId.toString())))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.title").value("Updated Meetup"))
                .andExpect(jsonPath("$.data.location").value("New Hall"))
                .andExpect(jsonPath("$.data.timeZone").value("Asia/Kolkata"));

        when(eventService.updateEvent(eq(eventId), any()))
                .thenThrow(new UnauthorizedEventOperationException("Only the event creator can modify this event"));

        mockMvc.perform(put("/api/events/{eventId}", eventId)
                        .with(jwt().jwt(j -> j.claim("userId", otherUserId.toString())))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }
}
