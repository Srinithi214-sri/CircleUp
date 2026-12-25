package com.circleup.media_service.model;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.CreationTimestamp;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

// Metadata for one stored file; the schema is owned by Flyway (V1__create_media_table.sql)
@Entity
@Table(name = "media")
@Getter
@Setter
public class Media {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "file_name", nullable = false)
    private String fileName;

    // Key of the object in the SeaweedFS bucket
    @Column(name = "object_key", nullable = false, unique = true, length = 1024)
    private String objectKey;

    @Column(name = "content_type", nullable = false)
    private String contentType;

    // Size in bytes
    @Column(name = "file_size", nullable = false)
    private long fileSize;

    // userId claim of the uploader's JWT
    @Column(name = "uploaded_by", nullable = false)
    private UUID uploadedBy;

    // Group the image belongs to; null for a personal upload (Flyway V2)
    @Column(name = "group_id")
    private UUID groupId;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
}
