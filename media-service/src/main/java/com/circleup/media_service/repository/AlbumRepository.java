package com.circleup.media_service.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.circleup.media_service.model.Album;

public interface AlbumRepository extends JpaRepository<Album, UUID> {

    // Newest first; id breaks ties so the order is stable
    List<Album> findByGroupIdOrderByCreatedAtDescIdAsc(UUID groupId);
}
