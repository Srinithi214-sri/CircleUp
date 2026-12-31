package com.circleup.media_service.controller;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.multipart.MultipartFile;

import com.circleup.media_service.dto.UpiQrResponse;
import com.circleup.media_service.exception.GlobalExceptionHandler;
import com.circleup.media_service.exception.NotGroupMemberException;
import com.circleup.media_service.exception.UpiQrConflictException;
import com.circleup.media_service.exception.UpiQrNotFoundException;
import com.circleup.media_service.security.AuthenticatedUser;
import com.circleup.media_service.service.MediaService;
import com.circleup.media_service.service.UpiQrService;

// The HTTP side of the QR endpoints: the owner always comes from the authenticated principal,
// "/api/media/upi-qr" is never taken for a media ID, and errors keep the usual statuses.
// MediaController is registered too, to prove its "/{mediaId}" routes don't catch these paths.
@ExtendWith(MockitoExtension.class)
class UpiQrControllerTest {

    private static final String TOKEN = "header.payload.signature";
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};

    @Mock private UpiQrService upiQrService;
    @Mock private MediaService mediaService;

    private MockMvc mvc;

    private final UUID me = UUID.randomUUID();
    private final UUID owner = UUID.randomUUID();
    private final UUID group = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders
                .standaloneSetup(new UpiQrController(upiQrService), new MediaController(mediaService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .build();
        AuthenticatedUser user = new AuthenticatedUser(me, "me@example.com", "USER");
        SecurityContextHolder.getContext()
                .setAuthentication(UsernamePasswordAuthenticationToken.authenticated(user, null, List.of()));
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    private UpiQrResponse qrOf(UUID ownerId) {
        Instant at = Instant.parse("2026-12-30T10:00:00Z");
        return new UpiQrResponse(ownerId, "image/png", PNG.length, at, at);
    }

    private static MockMultipartFile file() {
        return new MockMultipartFile("file", "qr.png", "image/png", PNG);
    }

    @Test
    void theFirstUploadAnswers201ForTheAuthenticatedUserEvenIfAnotherOwnerIsSent() throws Exception {
        when(upiQrService.upload(any(MultipartFile.class), eq(me)))
                .thenReturn(new UpiQrService.SavedQr(qrOf(me), true));

        mvc.perform(multipart(HttpMethod.PUT, "/api/media/upi-qr").file(file())
                        .param("ownerId", owner.toString()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.ownerId").value(me.toString()))
                .andExpect(jsonPath("$.objectKey").doesNotExist());

        verify(upiQrService).upload(any(MultipartFile.class), eq(me));
    }

    @Test
    void aReplacementAnswers200() throws Exception {
        when(upiQrService.upload(any(MultipartFile.class), eq(me)))
                .thenReturn(new UpiQrService.SavedQr(qrOf(me), false));

        mvc.perform(multipart(HttpMethod.PUT, "/api/media/upi-qr").file(file()))
                .andExpect(status().isOk());
    }

    @Test
    void aMissingFileIs400() throws Exception {
        mvc.perform(multipart(HttpMethod.PUT, "/api/media/upi-qr"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(upiQrService);
    }

    @Test
    void ownQrIsServedByTheQrEndpointNotTheMediaMetadataEndpoint() throws Exception {
        when(upiQrService.getOwn(me)).thenReturn(qrOf(me));

        mvc.perform(get("/api/media/upi-qr"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ownerId").value(me.toString()));

        verifyNoInteractions(mediaService);
    }

    @Test
    void noQrIs404() throws Exception {
        when(upiQrService.getOwn(me)).thenThrow(new UpiQrNotFoundException());

        mvc.perform(get("/api/media/upi-qr"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    void deletingIs204AndNeverDeletesAPhoto() throws Exception {
        mvc.perform(delete("/api/media/upi-qr"))
                .andExpect(status().isNoContent());

        verify(upiQrService).delete(me);
        verifyNoInteractions(mediaService);
    }

    @Test
    void aConflictIs409() throws Exception {
        when(upiQrService.upload(any(MultipartFile.class), eq(me))).thenThrow(new UpiQrConflictException());

        mvc.perform(multipart(HttpMethod.PUT, "/api/media/upi-qr").file(file()))
                .andExpect(status().isConflict());
    }

    @Test
    void anotherMembersImageIsStreamedUncachedWithTheCallersToken() throws Exception {
        when(upiQrService.getImageForViewer(owner, group, me, TOKEN)).thenReturn(
                new MediaService.StoredFile(new ByteArrayInputStream(PNG), "image/png", PNG.length, null));

        mvc.perform(get("/api/media/upi-qr/users/{ownerId}/image", owner)
                        .param("groupId", group.toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + TOKEN))
                .andExpect(status().isOk())
                .andExpect(content().contentType("image/png"))
                .andExpect(content().bytes(PNG))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"));
    }

    @Test
    void notSharingTheGroupIs403() throws Exception {
        when(upiQrService.getForViewer(owner, group, me, TOKEN)).thenThrow(new NotGroupMemberException(group));

        mvc.perform(get("/api/media/upi-qr/users/{ownerId}", owner)
                        .param("groupId", group.toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + TOKEN))
                .andExpect(status().isForbidden());
    }
}
