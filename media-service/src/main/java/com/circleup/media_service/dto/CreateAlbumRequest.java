package com.circleup.media_service.dto;

import java.util.UUID;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Body of POST /api/media/albums. */
public record CreateAlbumRequest(
        @NotBlank @Size(max = 100) String name,
        @NotNull UUID groupId) {
}
