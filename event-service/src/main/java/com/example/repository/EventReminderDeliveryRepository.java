package com.example.repository;

import com.example.entity.EventReminderDelivery;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface EventReminderDeliveryRepository extends JpaRepository<EventReminderDelivery, UUID> {
    Optional<EventReminderDelivery> findByJobIdAndUserId(UUID jobId, UUID userId);

    List<EventReminderDelivery> findByJobId(UUID jobId);
}
