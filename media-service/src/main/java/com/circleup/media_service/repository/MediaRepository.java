
package com.circleup.media_service.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.circleup.media_service.model.Media;

public interface MediaRepository extends JpaRepository<Media, UUID> {

    List<Media> findAllByAlbumIdOrderByCreatedAtDesc(UUID albumId);

    // One uploader's images in one group, newest first
    List<Media> findAllByGroupIdAndUploadedByOrderByCreatedAtDesc(UUID groupId, UUID uploadedBy);
}