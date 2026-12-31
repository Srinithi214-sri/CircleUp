package com.circleup.media_service.dto;

import java.time.LocalDateTime;
import java.util.UUID;

import com.circleup.media_service.model.Album;

public record AlbumResponse(
        UUID id,
        String name,
        UUID groupId,
        UUID createdBy,
        LocalDateTime createdAt) {

    public static AlbumResponse from(Album album) {
        return new AlbumResponse(
                album.getId(),
                album.getName(),
                album.getGroupId(),
                album.getCreatedBy(),
                album.getCreatedAt());
    }
}
