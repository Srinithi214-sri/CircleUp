package com.circleup.call_service;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CallRecordRepository extends JpaRepository<CallRecord, UUID> {
    Optional<CallRecord> findByEventIdAndStatus(UUID eventId, String status);

    List<CallRecord> findByStatus(String status);

    List<CallRecord> findByStatusAndGroupId(String status, UUID groupId);

    List<CallRecord> findByCallIdInAndStatus(List<UUID> callIds, String status);

    Page<CallRecord> findByCallIdInOrderByStartedAtDesc(List<UUID> callIds, Pageable pageable);
}
