package com.circleup.call_service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.SignedJWT;

class CallControllerTest extends IntegrationTest {

    @Test
    void aMemberGetsATokenForTheirCirclesRoomOnly() throws Exception {
        String body = mvc.perform(post("/calls/{id}/join", group)
                        .header("Authorization", TestJwt.bearer(TestJwt.validToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.url").value("wss://test.livekit.cloud"))
                .andReturn().getResponse().getContentAsString();

        SignedJWT token = SignedJWT.parse(JsonPath.<String>read(body, "$.token"));
        assertThat(token.verify(new MACVerifier(SECRET))).isTrue();
        assertThat(token.getJWTClaimsSet().getIssuer()).isEqualTo("test-key");
        assertThat(token.getJWTClaimsSet().getSubject()).isEqualTo(TestJwt.USER_ID.toString());
        assertThat(token.getJWTClaimsSet().getJSONObjectClaim("video"))
                .isEqualTo(Map.of("roomJoin", true, "room", "call-" + JsonPath.<String>read(body, "$.callId")));
    }

    @Test
    void someoneOutsideTheCircleIsRefused() throws Exception {
        mvc.perform(post("/calls/{id}/join", UUID.randomUUID())
                        .header("Authorization", TestJwt.bearer(TestJwt.validToken())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.token").doesNotExist());
    }

    @Test
    void withoutALoginItIs401() throws Exception {
        mvc.perform(post("/calls/{id}/join", group)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/calls/active")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/calls/history")).andExpect(status().isUnauthorized());
    }

    @Test
    void callHistoryEndpointReturnsPageForAuthenticatedUser() throws Exception {
        mvc.perform(get("/api/calls/history")
                        .param("page", "0")
                        .param("size", "10")
                        .header("Authorization", TestJwt.bearer(TestJwt.validToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isArray())
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(10));
    }

    @Test
    void activeCallsEndpointReturnsJsonForAuthenticatedUser() throws Exception {
        mvc.perform(get("/api/calls/active")
                        .param("groupId", group.toString())
                        .header("Authorization", TestJwt.bearer(TestJwt.validToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray());
    }

    @Test
    void theHealthcheckNeedsNoLogin() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));
        mvc.perform(get("/actuator/env")).andExpect(status().isUnauthorized());
    }
}
