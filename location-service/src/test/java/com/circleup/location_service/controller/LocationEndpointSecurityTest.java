package com.circleup.location_service.controller;

import static com.circleup.location_service.controller.TestJwt.USER_ID;
import static com.circleup.location_service.controller.TestJwt.bearer;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.circleup.location_service.config.SecurityConfig;
import com.circleup.location_service.dto.LiveLocationResponse;
import com.circleup.location_service.dto.LocationPinResponse;
import com.circleup.location_service.dto.LocationSharingResponse;
import com.circleup.location_service.exception.AuthenticationRequiredException;
import com.circleup.location_service.exception.GroupServiceUnavailableException;
import com.circleup.location_service.service.GroupAuthorization;
import com.circleup.location_service.service.GroupMembershipClient;
import com.circleup.location_service.service.LiveLocationService;
import com.circleup.location_service.service.LocationPinService;

/**
 * JWT validation and group authorization for every live-sharing and pin endpoint, through the real
 * SecurityConfig, CurrentUserProvider and GroupAuthorization. The services and the gRPC client are
 * mocked, so neither Valkey nor group-service is needed.
 */
@WebMvcTest(controllers = {LiveLocationController.class, LocationPinController.class})
@Import({SecurityConfig.class, CurrentUserProvider.class, GroupAuthorization.class})
class LocationEndpointSecurityTest {

    private static final UUID GROUP = UUID.fromString("9a8b7c6d-5e4f-4a3b-8c2d-1e0f9a8b7c6d");
    private static final String PINS = "/api/locations/pins/groups/" + GROUP;

    @DynamicPropertySource
    static void jwtPublicKey(DynamicPropertyRegistry registry) {
        TestJwt.registerPublicKey(registry);
    }

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private LiveLocationService liveLocationService;

    @MockitoBean
    private LocationPinService locationPinService;

    @MockitoBean
    private GroupMembershipClient groupMembershipClient;

    // ---------- JWT ----------

    @Test
    void missingTokenIs401() throws Exception {
        mvc.perform(get(PINS)).andExpect(status().isUnauthorized());
        verifyNoInteractions(groupMembershipClient, locationPinService);
    }

    @Test
    void invalidTokensAre401() throws Exception {
        expect401(TestJwt.tokenSignedWith(TestJwt.OTHER_KEYS.getPrivate()));
        expect401(TestJwt.hs256Token());
        expect401("not-a-jwt");
        expect401(TestJwt.token(claims -> claims
                .issueTime(Date.from(Instant.now().minusSeconds(7200)))
                .expirationTime(Date.from(Instant.now().minusSeconds(3600)))));
        expect401(TestJwt.token(claims -> claims.expirationTime(null)));
        verifyNoInteractions(groupMembershipClient, locationPinService);
    }

    @Test
    void tokenWithoutAValidUuidUserIdIs401() throws Exception {
        expect401(TestJwt.token(claims -> claims.claim("userId", null)));
        expect401(TestJwt.token(claims -> claims.claim("userId", "not-a-uuid")));
        expect401(TestJwt.token(claims -> claims.claim("userId", "1-1-1-1-1")));
        verifyNoInteractions(groupMembershipClient, locationPinService);
    }

    @Test
    void validTokenIsAcceptedAndForwardedToGroupService() throws Exception {
        String token = TestJwt.validToken();
        when(groupMembershipClient.isMember(GROUP, USER_ID, token)).thenReturn(true);
        when(locationPinService.getActivePins(GROUP)).thenReturn(List.of());

        mvc.perform(get(PINS).header(HttpHeaders.AUTHORIZATION, bearer(token))).andExpect(status().isOk());
        // userId from the token's userId claim (not sub), and the original token forwarded
        verify(groupMembershipClient).isMember(GROUP, USER_ID, token);
    }

    // ---------- live sharing ----------

    @Test
    void startSharingRequiresMembership() throws Exception {
        member(true);
        when(liveLocationService.startSharing(USER_ID, GROUP, 60)).thenReturn(
                new LocationSharingResponse(UUID.randomUUID(), USER_ID, GROUP, Instant.now(), Instant.now(), true));
        // A userId in the body is ignored: the session is always the caller's
        String body = "{\"groupId\":\"" + GROUP + "\",\"durationMinutes\":60,\"userId\":\"" + UUID.randomUUID() + "\"}";

        send(post("/api/locations/live/sessions"), body).andExpect(status().isCreated());
        verify(liveLocationService).startSharing(USER_ID, GROUP, 60);

        member(false);
        send(post("/api/locations/live/sessions"), body).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403));
        verify(liveLocationService, times(1)).startSharing(any(), any(), anyInt());
    }

    @Test
    void everyLocationUpdateChecksMembership() throws Exception {
        member(true);
        when(liveLocationService.updateLocation(eq(USER_ID), eq(GROUP), anyDouble(), anyDouble()))
                .thenReturn(new LiveLocationResponse(USER_ID, GROUP, 12.9, 77.6, Instant.now(), Instant.now().plusSeconds(600)));
        String body = "{\"groupId\":\"" + GROUP + "\",\"latitude\":12.9,\"longitude\":77.6}";

        send(put("/api/locations/live"), body).andExpect(status().isOk());
        send(put("/api/locations/live"), body).andExpect(status().isOk());
        verify(groupMembershipClient, times(2)).isMember(eq(GROUP), eq(USER_ID), any());

        // Removed from the group mid-session: the next update is refused
        member(false);
        send(put("/api/locations/live"), body).andExpect(status().isForbidden());
        verify(liveLocationService, times(2)).updateLocation(any(), any(), anyDouble(), anyDouble());
    }

    @Test
    void stopSharingWorksWithoutMembership() throws Exception {
        member(false);

        mvc.perform(delete("/api/locations/live/sessions/" + GROUP).header(HttpHeaders.AUTHORIZATION, bearer(TestJwt.validToken())))
                .andExpect(status().isNoContent());
        verify(liveLocationService).stopSharing(USER_ID, GROUP);
        verifyNoInteractions(groupMembershipClient);
    }

    @Test
    void viewingGroupLocationsRequiresMembership() throws Exception {
        member(false);
        authorized(get("/api/locations/live/groups/" + GROUP)).andExpect(status().isForbidden());
        verify(liveLocationService, never()).getActiveGroupLocations(any());

        member(true);
        when(liveLocationService.getActiveGroupLocations(GROUP)).thenReturn(List.of());
        authorized(get("/api/locations/live/groups/" + GROUP)).andExpect(status().isOk());
    }

    // ---------- pins ----------

    @Test
    void creatingAPinRequiresMembership() throws Exception {
        String body = "{\"groupId\":\"" + GROUP + "\",\"latitude\":12.9,\"longitude\":77.6}";
        member(false);
        send(post("/api/locations/pins"), body).andExpect(status().isForbidden());
        verify(locationPinService, never()).createPin(any(), any(), anyDouble(), anyDouble());

        member(true);
        when(locationPinService.createPin(USER_ID, GROUP, 12.9, 77.6)).thenReturn(
                new LocationPinResponse(UUID.randomUUID(), USER_ID, GROUP, 12.9, 77.6, Instant.now(), Instant.now()));
        send(post("/api/locations/pins"), body).andExpect(status().isCreated());
    }

    @Test
    void viewingGroupPinsRequiresMembership() throws Exception {
        member(false);
        authorized(get(PINS)).andExpect(status().isForbidden());
        verify(locationPinService, never()).getActivePins(any());
    }

    // ---------- group-service failures and bad IDs ----------

    @Test
    void groupServiceRejectingTheTokenIs401AndUnavailableIs503() throws Exception {
        doThrow(new AuthenticationRequiredException("Group Service rejected the token"))
                .when(groupMembershipClient).isMember(any(), any(), any());
        authorized(get(PINS)).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.status").value(401));

        doThrow(new GroupServiceUnavailableException(new RuntimeException("UNAVAILABLE")))
                .when(groupMembershipClient).isMember(any(), any(), any());
        authorized(get(PINS)).andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.status").value(503));
        verifyNoInteractions(locationPinService);
    }

    @Test
    void groupIdsMustBeUuids() throws Exception {
        authorized(get("/api/locations/pins/groups/not-a-uuid")).andExpect(status().isBadRequest());
        send(post("/api/locations/pins"), "{\"groupId\":\"not-a-uuid\",\"latitude\":1,\"longitude\":1}")
                .andExpect(status().isBadRequest());
        verifyNoInteractions(groupMembershipClient);
    }

    private void member(boolean member) {
        when(groupMembershipClient.isMember(eq(GROUP), eq(USER_ID), any())).thenReturn(member);
    }

    private void expect401(String token) throws Exception {
        mvc.perform(get(PINS).header(HttpHeaders.AUTHORIZATION, bearer(token))).andExpect(status().isUnauthorized());
    }

    private ResultActions authorized(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request)
            throws Exception {
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer(TestJwt.validToken())));
    }

    private ResultActions send(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request, String body)
            throws Exception {
        return authorized(request.contentType(MediaType.APPLICATION_JSON).content(body));
    }
}
