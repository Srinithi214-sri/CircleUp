package com.circleup.media_service.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.circleup.media_service.dto.MediaResponse;
import com.circleup.media_service.security.AuthenticatedUser;
import com.circleup.media_service.service.MediaService;

// Favorites (bookmarks) of the current user, who always comes from the verified JWT.
// Requires a valid JWT (SecurityConfig); without one the request gets 401 before reaching here.
@RestController
@RequestMapping("/api/media")
public class FavoriteController {

    private final MediaService mediaService;

    public FavoriteController(MediaService mediaService) {
        this.mediaService = mediaService;
    }

    /** Adds a favorite; repeating it is safe. Only for media the caller can view. */
    @PutMapping("/{mediaId}/favorite")
    public ResponseEntity<Void> addFavorite(
            @PathVariable UUID mediaId,
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {

        mediaService.addFavorite(mediaId, user.userId(), BearerTokens.from(authorization));
        return ResponseEntity.noContent().build();
    }

    /** Removes the caller's own favorite; repeating it, or removing one that isn't there, is safe. */
    @DeleteMapping("/{mediaId}/favorite")
    public ResponseEntity<Void> removeFavorite(
            @PathVariable UUID mediaId,
            @AuthenticationPrincipal AuthenticatedUser user) {

        mediaService.removeFavorite(mediaId, user.userId());
        return ResponseEntity.noContent().build();
    }

    /** The caller's favorites they can still view, most recently favorited first. */
    @GetMapping("/favorites")
    public List<MediaResponse> getFavorites(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {

        return mediaService.getFavorites(user.userId(), BearerTokens.from(authorization));
    }
}
