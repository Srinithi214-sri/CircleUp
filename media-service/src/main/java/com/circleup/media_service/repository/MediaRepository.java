package com.circleup.media_service.repository;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.circleup.media_service.model.Media;

public interface MediaRepository extends JpaRepository<Media, UUID> {
}
