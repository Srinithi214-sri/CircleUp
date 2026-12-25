package com.circleup.media_service.controller;

import java.util.UUID;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.circleup.media_service.dto.MediaResponse;
import com.circleup.media_service.security.AuthenticatedUser;
import com.circleup.media_service.service.MediaService;

// Requires a valid JWT (SecurityConfig); without one the request gets 401 before reaching here.
@RestController
@RequestMapping("/api/media")
public class MediaController {

    private static final String BEARER_PREFIX = "Bearer ";

    private final MediaService mediaService;

    public MediaController(MediaService mediaService) {
        this.mediaService = mediaService;
    }

    /**
     * Uploads an image. Without groupId it is a personal upload; with groupId the caller must be
     * a member of that group.
     */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<MediaResponse> upload(
            @RequestPart("file") MultipartFile file,
            @RequestParam(required = false) UUID groupId,
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {

        // JwtAuthenticationFilter only authenticates "Bearer <token>" headers, so the prefix is there
        String bearerToken = authorization.substring(BEARER_PREFIX.length()).trim();

        MediaResponse created = mediaService.upload(file, groupId, user.userId(), bearerToken);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }
}
