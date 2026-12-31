package com.example.circleup.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.example.circleup.model.Notification;

public interface NotificationRepository extends JpaRepository<Notification, UUID> {

    List<Notification> findTop50ByRecipientIdOrderByCreatedAtDesc(UUID recipientId);

    List<Notification> findTop50ByRecipientIdAndTypeNotOrderByCreatedAtDesc(UUID recipientId, String excludedType);

    Optional<Notification> findByIdAndRecipientId(UUID id, UUID recipientId);

    @Modifying
    @Query("update Notification n set n.read = true where n.recipientId = :recipientId and n.read = false and n.type <> :excludedType")
    int markAllAsRead(@Param("recipientId") UUID recipientId, @Param("excludedType") String excludedType);

    //One DELETE statement for all of them, instead of loading each row first. Returns how many were deleted.
    @Modifying
    @Query("delete from Notification n where n.groupId = :groupId")
    int deleteByGroupId(@Param("groupId") UUID groupId);
}
