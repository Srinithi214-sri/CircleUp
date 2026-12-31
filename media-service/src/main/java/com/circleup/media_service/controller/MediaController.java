package com.circleup.media_service.controller;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.List;

import org.springframework.core.io.InputStreamResource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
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

    private final MediaService mediaService;

    public MediaController(MediaService mediaService) {
        this.mediaService = mediaService;
    }

    /**
     * Uploads an image. Without groupId it is a personal upload; with groupId the caller must be
     * a member of that group. With albumId (which needs groupId) the image goes into that album,
     * which must belong to the group.
     */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<MediaResponse> upload(
            @RequestPart("file") MultipartFile file,
            @RequestParam(required = false) UUID groupId,
            @RequestParam(required = false) UUID albumId,
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {

        MediaResponse created = mediaService.upload(
                file, groupId, albumId, user.userId(), BearerTokens.from(authorization));
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }


    /**
     * Lists all photos belonging to an album.
     */
    @GetMapping("/albums/{albumId}/photos")
    public List<MediaResponse> getAlbumPhotos(
            @PathVariable UUID albumId,
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {

        return mediaService.getAlbumPhotos(
                albumId,
                user.userId(),
                BearerTokens.from(authorization));
    }

    /** The caller's own photos in a group, newest first. Members of the group only. */
    @GetMapping("/groups/{groupId}/photos")
    public List<MediaResponse> getMyGroupPhotos(
            @PathVariable UUID groupId,
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {

        return mediaService.getMyGroupPhotos(groupId, user.userId(), BearerTokens.from(authorization));
    }

    /** Metadata for one image (no bytes). Used by chat-service to validate group attachments. */
    @GetMapping("/{mediaId}")
    public MediaResponse getMetadata(
            @PathVariable UUID mediaId,
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {

        return mediaService.getMetadata(mediaId, user.userId(), BearerTokens.from(authorization));
    }

    /** The original image, as a file download with its original name. */
    @GetMapping("/{mediaId}/download")
    public ResponseEntity<InputStreamResource> download(
            @PathVariable UUID mediaId,
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {

        MediaService.StoredFile file = mediaService.download(mediaId, user.userId(), BearerTokens.from(authorization));
        // filename* (RFC 5987) safely encodes quotes and non-ASCII characters in the name
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(file.fileName(), StandardCharsets.UTF_8)
                .build();
        return stream(file, disposition);
    }

    /** The JPEG thumbnail, shown inline (for example in an img tag). 404 if the image has none. */
    @GetMapping("/{mediaId}/thumbnail")
    public ResponseEntity<InputStreamResource> thumbnail(
            @PathVariable UUID mediaId,
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {

        MediaService.StoredFile file = mediaService.thumbnail(mediaId, user.userId(), BearerTokens.from(authorization));
        return stream(file, ContentDisposition.inline().build());
    }

    @DeleteMapping("/{mediaId}")
    public ResponseEntity<Void> delete(
            @PathVariable UUID mediaId,
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {

        mediaService.delete(mediaId, user.userId(), BearerTokens.from(authorization));
        return ResponseEntity.noContent().build();
    }

    // Streams straight from SeaweedFS; Spring closes the stream once it is written
    private static ResponseEntity<InputStreamResource> stream(MediaService.StoredFile file, ContentDisposition disposition) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(file.contentType()))
                .contentLength(file.contentLength())
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .body(new InputStreamResource(file.content()));
    }
}
