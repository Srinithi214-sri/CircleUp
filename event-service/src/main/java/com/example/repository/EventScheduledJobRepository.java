package com.example.repository;

import com.example.entity.EventScheduledJob;
import com.example.entity.JobStatus;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface EventScheduledJobRepository extends JpaRepository<EventScheduledJob, UUID> {
    Optional<EventScheduledJob> findByIdempotencyKey(String idempotencyKey);

    List<EventScheduledJob> findByEventIdAndStatus(UUID eventId, JobStatus status);

    @Modifying
    @Query("""
            UPDATE EventScheduledJob j
            SET j.status = 'CANCELLED', j.lockedBy = NULL, j.lockedUntil = NULL, j.updatedAt = :now
            WHERE j.eventId = :eventId AND j.status IN ('PENDING', 'RUNNING')
            """)
    int cancelPendingForEvent(@Param("eventId") UUID eventId, @Param("now") Instant now);

    /**
     * Atomically claims due PENDING jobs and stale-lease RUNNING jobs across replicas
     * without blocking peer workers (PostgreSQL SKIP LOCKED).
     */
    @Query(value = """
            SELECT * FROM event_scheduled_jobs
            WHERE (status = 'PENDING' AND next_attempt_at <= :now)
               OR (status = 'RUNNING' AND locked_until < :now)
            ORDER BY next_attempt_at ASC
            LIMIT :batchSize
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<EventScheduledJob> claimDueJobsForUpdate(@Param("now") Instant now, @Param("batchSize") int batchSize);

    @Query("""
            SELECT j FROM EventScheduledJob j
            WHERE j.status = 'PENDING' AND j.nextAttemptAt <= :now
            ORDER BY j.nextAttemptAt ASC
            """)
    List<EventScheduledJob> findDuePending(@Param("now") Instant now);
}
