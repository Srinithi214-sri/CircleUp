package com.circleup.media_service.repository;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.circleup.media_service.model.UpiQrCode;

// Keyed by the owner's user ID
public interface UpiQrCodeRepository extends JpaRepository<UpiQrCode, UUID> {
}
