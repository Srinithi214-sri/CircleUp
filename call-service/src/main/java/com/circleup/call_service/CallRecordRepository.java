package com.circleup.call_service;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

public interface CallRecordRepository extends JpaRepository<CallRecord, UUID> {

    /** Locks the call's row until the transaction ends, so changes to one call happen one after another. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from CallRecord c where c.callId = :callId")
    Optional<CallRecord> findForUpdate(@Param("callId") UUID callId);

    Optional<CallRecord> findByEventIdAndStatus(UUID eventId, String status);

    @Query("select c from CallRecord c where c.groupId = :groupId and c.eventId is null and c.status = 'ACTIVE'")
    Optional<CallRecord> findActiveCircleCall(@Param("groupId") UUID groupId);

    Optional<CallRecord> findByRoomNameAndStatus(String roomName, String status);

    List<CallRecord> findByStatus(String status);

    List<CallRecord> findByStatusAndGroupId(String status, UUID groupId);

    /** Active calls in the circles this user was in when each call started. */
    @Query(nativeQuery = true, value = """
            select c.* from calls c join call_audience a on a.call_id = c.call_id
            where a.user_id = :userId and c.status = 'ACTIVE'
            order by c.started_at desc
            """)
    List<CallRecord> findActiveInCirclesOf(@Param("userId") UUID userId);

    @Query(nativeQuery = true, value = "select * from calls where status = 'ENDED' and room_open")
    List<CallRecord> findEndedWithOpenRoom();

    @Query(value = """
            select c from CallRecord c, CallParticipant p
            where p.callId = c.callId and p.userId = :userId
              and (c.endedReason is null or c.endedReason <> 'CIRCLE_DELETED')
            order by c.startedAt desc, c.callId
            """, countQuery = """
            select count(c) from CallRecord c, CallParticipant p
            where p.callId = c.callId and p.userId = :userId
              and (c.endedReason is null or c.endedReason <> 'CIRCLE_DELETED')
            """)
    Page<CallRecord> findHistoryOf(@Param("userId") UUID userId, Pageable pageable);
}
