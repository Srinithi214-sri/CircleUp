package com.circleup.media_service.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.circleup.media_service.dto.MediaResponse;
import com.circleup.media_service.exception.NotGroupMemberException;
import com.circleup.media_service.exception.OperationNotPermittedException;
import com.circleup.media_service.model.Media;
import com.circleup.media_service.repository.MediaFavoriteRepository;
import com.circleup.media_service.repository.MediaRepository;

import software.amazon.awssdk.services.s3.S3Client;

@ExtendWith(MockitoExtension.class)
class MediaMetadataServiceTest {
    @Mock private S3Client s3Client;
    @Mock private MediaRepository mediaRepository;
    @Mock private MediaFavoriteRepository favoriteRepository;
    @Mock private GroupMembershipClient groupMembershipClient;
    @Mock private AlbumService albumService;
    @Mock private ThumbnailService thumbnailService;

    private MediaService mediaService;

    @BeforeEach
    void setUp() {
        mediaService = new MediaService(
                s3Client, mediaRepository, favoriteRepository, groupMembershipClient, albumService, thumbnailService, "circleup-images");
    }

    @Test
    void groupMemberCanReadMetadataAndNonMemberIsRejected() {
        UUID mediaId = UUID.randomUUID();
        UUID groupId = UUID.randomUUID();
        UUID member = UUID.randomUUID();
        UUID outsider = UUID.randomUUID();

        Media media = new Media();
        media.setId(mediaId);
        media.setFileName("pitch.jpg");
        media.setContentType("image/jpeg");
        media.setFileSize(2048L);
        media.setUploadedBy(member);
        media.setGroupId(groupId);
        media.setThumbnailKey("thumbnails/" + mediaId + ".jpg");
        media.setCreatedAt(Instant.parse("2026-12-29T10:00:00Z"));

        when(mediaRepository.findById(mediaId)).thenReturn(Optional.of(media));
        when(groupMembershipClient.isMember(groupId, member, "tok-m")).thenReturn(true);
        when(groupMembershipClient.isMember(groupId, outsider, "tok-o")).thenReturn(false);

        MediaResponse response = mediaService.getMetadata(mediaId, member, "tok-m");
        assertThat(response.id()).isEqualTo(mediaId);
        assertThat(response.groupId()).isEqualTo(groupId);
        assertThat(response.fileName()).isEqualTo("pitch.jpg");
        assertThat(response.hasThumbnail()).isTrue();

        assertThatThrownBy(() -> mediaService.getMetadata(mediaId, outsider, "tok-o"))
                .isInstanceOf(NotGroupMemberException.class);
    }

    @Test
    void personalImageMetadataIsUploaderOnly() {
        UUID mediaId = UUID.randomUUID();
        UUID owner = UUID.randomUUID();
        UUID other = UUID.randomUUID();

        Media media = new Media();
        media.setId(mediaId);
        media.setFileName("private.png");
        media.setContentType("image/png");
        media.setFileSize(100L);
        media.setUploadedBy(owner);
        media.setGroupId(null);

        when(mediaRepository.findById(mediaId)).thenReturn(Optional.of(media));

        assertThat(mediaService.getMetadata(mediaId, owner, "tok-owner").id()).isEqualTo(mediaId);
        assertThatThrownBy(() -> mediaService.getMetadata(mediaId, other, "tok-other"))
                .isInstanceOf(OperationNotPermittedException.class);
    }
}
