package com.circleup.media_service.controller;

import java.util.UUID;

import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.circleup.media_service.dto.UpiQrResponse;
import com.circleup.media_service.security.AuthenticatedUser;
import com.circleup.media_service.service.MediaService;
import com.circleup.media_service.service.UpiQrService;

// UPI QR images: each user's own, viewable by people who share a group with them. The owner is
// always the caller from the verified JWT, never a request value.
// Requires a valid JWT (SecurityConfig); without one the request gets 401 before reaching here.
@RestController
@RequestMapping("/api/media/upi-qr")
public class UpiQrController {

    private final UpiQrService upiQrService;

    public UpiQrController(UpiQrService upiQrService) {
        this.upiQrService = upiQrService;
    }

    /** Uploads the caller's QR image, or replaces it. 201 for the first one, 200 for a replacement. */
    @PutMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<UpiQrResponse> upload(
            @RequestPart("file") MultipartFile file,
            @AuthenticationPrincipal AuthenticatedUser user) {

        UpiQrService.SavedQr saved = upiQrService.upload(file, user.userId());
        return ResponseEntity.status(saved.created() ? HttpStatus.CREATED : HttpStatus.OK).body(saved.qr());
    }

    /** The caller's own QR metadata. 404 if they have none. */
    @GetMapping
    public UpiQrResponse getOwn(@AuthenticationPrincipal AuthenticatedUser user) {
        return upiQrService.getOwn(user.userId());
    }

    /** The caller's own QR image. */
    @GetMapping("/image")
    public ResponseEntity<InputStreamResource> getOwnImage(@AuthenticationPrincipal AuthenticatedUser user) {
        return stream(upiQrService.getOwnImage(user.userId()));
    }

    @DeleteMapping
    public ResponseEntity<Void> delete(@AuthenticationPrincipal AuthenticatedUser user) {
        upiQrService.delete(user.userId());
        return ResponseEntity.noContent().build();
    }

    /** Another user's QR metadata. groupId: a group the caller shares with them. */
    @GetMapping("/users/{ownerId}")
    public UpiQrResponse getForViewer(
            @PathVariable UUID ownerId,
            @RequestParam(required = false) UUID groupId,
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {

        return upiQrService.getForViewer(ownerId, groupId, user.userId(), BearerTokens.from(authorization));
    }

    /** Another user's QR image, with the same rules as their metadata. */
    @GetMapping("/users/{ownerId}/image")
    public ResponseEntity<InputStreamResource> getImageForViewer(
            @PathVariable UUID ownerId,
            @RequestParam(required = false) UUID groupId,
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestHeader(HttpHeaders.AUTHORIZATION) String authorization) {

        return stream(upiQrService.getImageForViewer(ownerId, groupId, user.userId(), BearerTokens.from(authorization)));
    }

    // Shown inline and never cached: it is a payment identifier and can be replaced at any time
    private static ResponseEntity<InputStreamResource> stream(MediaService.StoredFile file) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(file.contentType()))
                .contentLength(file.contentLength())
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().build().toString())
                .body(new InputStreamResource(file.content()));
    }
}
