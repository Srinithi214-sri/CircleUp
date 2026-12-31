package com.circleup.call_service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

class LiveKitWebhookTest extends IntegrationTest {

    private UUID callId;
    private String body;

    @BeforeEach
    void aCallEverybodyLeft() {
        callId = callService.joinCircleCall(group, asha, "Asha", BEARER).callId();
        timeToConnectIsOver();
        body = "{\"event\":\"participant_left\",\"room\":{\"name\":\"" + call(callId).getRoomName() + "\"}}";
    }

    @Test
    void aSignedMessageMakesUsLookAtOnce() throws Exception {
        mvc.perform(webhook(body).header(HttpHeaders.AUTHORIZATION, signature(body, SECRET, 60)))
                .andExpect(status().isNoContent());
        assertThat(call(callId).isActive()).isFalse();
    }

    @Test
    void anythingElseIsRefused() throws Exception {
        mvc.perform(webhook(body)).andExpect(status().isUnauthorized());
        for (String wrong : new String[] {
                "nonsense",
                signature(body, "another-secret-that-is-at-least-32-bytes", 60),
                signature("{}", SECRET, 60), // Signed for another body
                signature(body, SECRET, -60), // Too old
                TestJwt.bearer(TestJwt.validToken())}) {
            mvc.perform(webhook(body).header(HttpHeaders.AUTHORIZATION, wrong)).andExpect(status().isUnauthorized());
        }
        assertThat(call(callId).isActive()).isTrue();
    }

    @Test
    void aRoomWeDoNotKnowIsIgnored() throws Exception {
        String other = "{\"event\":\"room_finished\",\"room\":{\"name\":\"other\"}}";
        mvc.perform(webhook(other).header(HttpHeaders.AUTHORIZATION, signature(other, SECRET, 60)))
                .andExpect(status().isNoContent());
        assertThat(call(callId).isActive()).isTrue();
    }

    private static MockHttpServletRequestBuilder webhook(String body) {
        return post(LiveKitWebhookController.PATH).contentType("application/webhook+json").content(body);
    }

    private static String signature(String body, String secret, int validSeconds) throws Exception {
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(body.getBytes(StandardCharsets.UTF_8));
        SignedJWT token = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), new JWTClaimsSet.Builder()
                .issuer("test-key")
                .expirationTime(Date.from(Instant.now().plusSeconds(validSeconds)))
                .claim("sha256", Base64.getEncoder().encodeToString(hash))
                .build());
        token.sign(new MACSigner(secret.getBytes(StandardCharsets.UTF_8)));
        return token.serialize();
    }
}
