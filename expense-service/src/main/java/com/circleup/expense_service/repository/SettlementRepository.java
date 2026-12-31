package com.circleup.expense_service.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.circleup.expense_service.model.Settlement;

import jakarta.persistence.LockModeType;

public interface SettlementRepository extends JpaRepository<Settlement, String> {

    /** Every settlement of the group, for balance and debt calculations. */
    List<Settlement> findByGroupId(String groupId);

    /** One page of the group's settlement history; paging and sorting are done by the database. */
    Page<Settlement> findByGroupId(String groupId, Pageable pageable);

    /** The payment recorded earlier with this Idempotency-Key, if any. */
    Optional<Settlement> findByGroupIdAndIdempotencyKey(String groupId, String idempotencyKey);

    /**
     * Loads a settlement and locks its row (SELECT ... FOR UPDATE) until the transaction ends.
     * A second request for the same settlement waits here, then sees what the first one saved.
     * Only inside a read-write transaction.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Settlement s where s.settlementId = :settlementId")
    Optional<Settlement> findByIdForUpdate(@Param("settlementId") String settlementId);
}
