package com.circleup.media_service.model;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.Setter;

// A user's UPI QR image; the schema is owned by Flyway (V7__create_upi_qr_codes_table.sql).
// Not a Media row, so no photo feature can list or open it.
@Entity
@Table(name = "upi_qr_codes")
@Getter
@Setter
public class UpiQrCode {

    // userId claim of the owner's JWT; one QR per user
    @Id
    @Column(name = "owner_id", nullable = false, updatable = false)
    private UUID ownerId;

    // Never returned to clients
    @Column(name = "object_key", nullable = false, unique = true, length = 1024)
    private String objectKey;

    @Column(name = "content_type", nullable = false)
    private String contentType;

    @Column(name = "file_size", nullable = false)
    private long fileSize;

    // Null until first saved, which is how Spring Data tells a new QR from a replacement.
    // Also stops two replacements at the same moment from both winning.
    @Version
    @Column(nullable = false)
    private Long version;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
