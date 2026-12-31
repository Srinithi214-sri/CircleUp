package com.circleup.call_service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.SignedJWT;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:call-test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "call.scheduler.enabled=false",
        "livekit.url=wss://test.livekit.cloud",
        "livekit.api-key=test-key",
        "livekit.api-secret=" + CallControllerTest.SECRET
})
@AutoConfigureMockMvc
class CallControllerTest {

    static final String SECRET = "a-test-secret-that-is-at-least-32-bytes";
    private static final UUID GROUP = UUID.randomUUID();

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private GroupMembershipClient groups;

    @MockitoBean
    private EventAccessClient eventAccess;

    // Would need Valkey
    @MockitoBean
    private CallEvents events;

    // Would need LiveKit
    @MockitoBean
    private LiveKitRooms rooms;

    @DynamicPropertySource
    static void publicKey(DynamicPropertyRegistry registry) {
        TestJwt.registerPublicKey(registry);
    }

    @Test
    void aMemberGetsATokenForTheirCirclesRoomOnly() throws Exception {
        when(groups.isMember(eq(GROUP), eq(TestJwt.USER_ID), any())).thenReturn(true);

        String body = mvc.perform(post("/calls/{id}/join", GROUP)
                        .header("Authorization", TestJwt.bearer(TestJwt.validToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.url").value("wss://test.livekit.cloud"))
                .andReturn().getResponse().getContentAsString();

        SignedJWT token = SignedJWT.parse(JsonPath.<String>read(body, "$.token"));
        assertThat(token.verify(new MACVerifier(SECRET))).isTrue();
        assertThat(token.getJWTClaimsSet().getIssuer()).isEqualTo("test-key");
        assertThat(token.getJWTClaimsSet().getSubject()).isEqualTo(TestJwt.USER_ID.toString());
        assertThat(token.getJWTClaimsSet().getJSONObjectClaim("video"))
                .isEqualTo(Map.of("roomJoin", true, "room", "circle-" + GROUP));
    }

    @Test
    void someoneOutsideTheCircleIsRefused() throws Exception {
        mvc.perform(post("/calls/{id}/join", GROUP).header("Authorization", TestJwt.bearer(TestJwt.validToken())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.token").doesNotExist());
    }

    @Test
    void withoutALoginItIs401() throws Exception {
        mvc.perform(post("/calls/{id}/join", GROUP)).andExpect(status().isUnauthorized());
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
                        .param("groupId", GROUP.toString())
                        .header("Authorization", TestJwt.bearer(TestJwt.validToken())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray());
    }
}
