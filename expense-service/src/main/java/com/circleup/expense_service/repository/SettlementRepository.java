package com.circleup.expense_service.repository;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Repository;

import com.circleup.expense_service.model.Settlement;
@Repository
public class SettlementRepository {
     private final Map<String, Settlement> settlements = new HashMap<>();

    public Settlement save(Settlement settlement) {
        settlements.put(settlement.getSettlementId(), settlement);
        return settlement;
    }

    public Optional<Settlement> findById(String settlementId) {
        return Optional.ofNullable(settlements.get(settlementId));
    }

    public List<Settlement> findAll() {
        return List.copyOf(settlements.values());
    }

    public void deleteById(String settlementId) {
        settlements.remove(settlementId);
    }
}
