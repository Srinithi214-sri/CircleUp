package com.example.chat.report;

import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MessageReportRepository extends JpaRepository<MessageReport, Long> {
    boolean existsByMessageIdAndReporterId(Long messageId, UUID reporterId);

    List<MessageReport> findByGroupIdAndReporterIdOrderByCreatedAtDesc(UUID groupId, UUID reporterId);

    List<MessageReport> findByStatusOrderByCreatedAtAsc(ReportStatus status, Pageable pageable);

    List<MessageReport> findAllByOrderByCreatedAtDesc(Pageable pageable);
}
