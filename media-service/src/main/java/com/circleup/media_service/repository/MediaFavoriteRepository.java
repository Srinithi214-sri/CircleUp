package com.circleup.media_service.repository;

import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import com.circleup.media_service.model.Media;
import com.circleup.media_service.model.MediaFavorite;

public interface MediaFavoriteRepository extends JpaRepository<MediaFavorite, MediaFavorite.Id> {

    // Idempotent: a second add, also a concurrent one, changes nothing instead of failing on the key
    @Transactional
    @Modifying
    @Query(value = "INSERT INTO media_favorites (user_id, media_id) VALUES (:userId, :mediaId) ON CONFLICT DO NOTHING",
            nativeQuery = true)
    int addFavorite(@Param("userId") UUID userId, @Param("mediaId") UUID mediaId);

    // Idempotent: removing a favorite that isn't there changes nothing
    @Transactional
    @Modifying
    @Query("DELETE FROM MediaFavorite f WHERE f.id.userId = :userId AND f.id.mediaId = :mediaId")
    int removeFavorite(@Param("userId") UUID userId, @Param("mediaId") UUID mediaId);

    // Which of these media the user has favorited, in one query; mediaIds must not be empty
    @Query("SELECT f.id.mediaId FROM MediaFavorite f WHERE f.id.userId = :userId AND f.id.mediaId IN :mediaIds")
    Set<UUID> findFavoriteMediaIds(@Param("userId") UUID userId, @Param("mediaIds") Collection<UUID> mediaIds);

    // The user's favorited media, most recently favorited first. Access is checked by the caller.
    @Query("SELECT m FROM MediaFavorite f JOIN Media m ON m.id = f.id.mediaId "
            + "WHERE f.id.userId = :userId ORDER BY f.createdAt DESC")
    List<Media> findFavoriteMedia(@Param("userId") UUID userId);
}
