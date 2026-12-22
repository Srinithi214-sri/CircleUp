package com.circleup.expense_service.repository;

import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import com.circleup.expense_service.model.Settlement;

public interface SettlementRepository extends JpaRepository<Settlement, String> {

    /** Every settlement of the group, for balance and debt calculations. */
    List<Settlement> findByGroupId(String groupId);

    /** One page of the group's settlement history; paging and sorting are done by the database. */
    Page<Settlement> findByGroupId(String groupId, Pageable pageable);
}
