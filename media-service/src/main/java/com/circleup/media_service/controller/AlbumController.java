package com.circleup.media_service.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.circleup.media_service.dto.AlbumResponse;
import com.circleup.media_service.dto.CreateAlbumRequest;
import com.circleup.media_service.security.AuthenticatedUser;
import com.circleup.media_service.service.AlbumService;

import jakarta.validation.Valid;

// Shared albums of a group. Requires a valid JWT (SecurityConfig); the membership and creator
// rules are in AlbumService.
@RestController
@RequestMapping("/api/media/albums")
public class AlbumController {

    private final AlbumService albumService;

    public AlbumController(AlbumService albumService) {
        this.albumService = albumService;
    }

    @PostMapping
    public ResponseEntity<AlbumResponse> create(
            @Valid @RequestBody CreateAlbumRequest request,
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {

        AlbumResponse created = albumService.create(request, user.userId(), BearerTokens.from(authorization));
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping("/group/{groupId}")
    public List<AlbumResponse> getGroupAlbums(
            @PathVariable UUID groupId,
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {

        return albumService.getGroupAlbums(groupId, user.userId(), BearerTokens.from(authorization));
    }

    @GetMapping("/{albumId}")
    public AlbumResponse getAlbum(
            @PathVariable UUID albumId,
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {

        return albumService.getAlbum(albumId, user.userId(), BearerTokens.from(authorization));
    }

    @DeleteMapping("/{albumId}")
    public ResponseEntity<Void> delete(
            @PathVariable UUID albumId,
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {

        albumService.delete(albumId, user.userId(), BearerTokens.from(authorization));
        return ResponseEntity.noContent().build();
    }
}
