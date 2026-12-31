package com.circleup.media_service.model;

import java.io.Serializable;
import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

// A user's favorite (bookmark) of a media item; the schema is owned by Flyway
// (V6__create_media_favorites_table.sql). Rows are added with an idempotent insert in
// MediaFavoriteRepository, so created_at comes from the database default.
@Entity
@Table(name = "media_favorites")
@Getter
@Setter
@NoArgsConstructor
public class MediaFavorite {

    @EmbeddedId
    private Id id;

    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    private Instant createdAt;

    /** The composite primary key: one favorite per user and media item. */
    @Embeddable
    @Getter
    @NoArgsConstructor
    @AllArgsConstructor
    @EqualsAndHashCode
    public static class Id implements Serializable {

        // userId claim of the user's JWT
        @Column(name = "user_id", nullable = false, updatable = false)
        private UUID userId;

        @Column(name = "media_id", nullable = false, updatable = false)
        private UUID mediaId;
    }
}
