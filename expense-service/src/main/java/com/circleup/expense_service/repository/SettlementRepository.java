// package com.circleup.expense_service.repository;

// import java.util.HashMap;
// import java.util.List;
// import java.util.Map;
// import java.util.Optional;

// import org.springframework.stereotype.Repository;

// import com.circleup.expense_service.model.Settlement;
// @Repository
// public class SettlementRepository {
//      private final Map<String, Settlement> settlements = new HashMap<>();

//     public Settlement save(Settlement settlement) {
//         settlements.put(settlement.getSettlementId(), settlement);
//         return settlement;
//     }

//     public Optional<Settlement> findById(String settlementId) {
//         return Optional.ofNullable(settlements.get(settlementId));
//     }

//     public List<Settlement> findAll() {
//         return List.copyOf(settlements.values());
//     }

//     public void deleteById(String settlementId) {
//         settlements.remove(settlementId);
//     }
// }

package com.circleup.expense_service.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.circleup.expense_service.model.Settlement;

public interface SettlementRepository extends JpaRepository<Settlement, String> {

    List<Settlement> findByGroupId(String groupId);

    List<Settlement> findByPaidBy(String paidBy);

    List<Settlement> findByPaidTo(String paidTo);

    List<Settlement> findByGroupIdOrderByCreatedAtDesc(String groupId);

    // One DELETE statement for all of them. Returns how many were deleted.
    @Modifying
    @Query("delete from Settlement s where s.groupId = :groupId")
    int deleteByGroupId(@Param("groupId") String groupId);
}