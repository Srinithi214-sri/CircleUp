package com.example.circleup.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.example.circleup.model.Notification;

public interface NotificationRepository extends JpaRepository<Notification, UUID> {

    List<Notification> findByRecipientIdAndTypeNotOrderByCreatedAtDescIdDesc(UUID recipientId, String excludedType,
                                                                             Limit limit);

    //The next ones after a given notification. Going by what was last seen, and not by a page number, means
    //that a new notification arriving meanwhile does not shift the pages (nobody sees one twice).
    @Query("""
            select n from Notification n
            where n.recipientId = :recipientId and n.type <> :excludedType
              and (n.createdAt < :createdAt or (n.createdAt = :createdAt and n.id < :id))
            order by n.createdAt desc, n.id desc
            """)
    List<Notification> findOlderThan(@Param("recipientId") UUID recipientId, @Param("excludedType") String excludedType,
                                     @Param("createdAt") Instant createdAt, @Param("id") UUID id, Limit limit);

    //Unread ones, except those in circles the user muted
    @Query("""
            select count(n) from Notification n
            where n.recipientId = :recipientId and n.read = false and n.type <> :excludedType
              and not exists (select 1 from NotificationPreferences p join p.mutedGroupIds g
                              where p.userId = :recipientId and g = n.groupId)
            """)
    long countUnread(@Param("recipientId") UUID recipientId, @Param("excludedType") String excludedType);

    Optional<Notification> findByIdAndRecipientId(UUID id, UUID recipientId);

    @Modifying
    @Query("update Notification n set n.read = true where n.recipientId = :recipientId and n.read = false and n.type <> :excludedType")
    int markAllAsRead(@Param("recipientId") UUID recipientId, @Param("excludedType") String excludedType);

    @Modifying
    @Query("""
            update Notification n set n.read = true
            where n.recipientId = :recipientId and n.groupId = :groupId and n.read = false and n.type <> :excludedType
            """)
    int markGroupAsRead(@Param("recipientId") UUID recipientId, @Param("groupId") UUID groupId,
                        @Param("excludedType") String excludedType);

    @Modifying
    @Query("delete from Notification n where n.createdAt < :before")
    int deleteCreatedBefore(@Param("before") Instant before);

    //One DELETE statement for all of them, instead of loading each row first. Returns how many were deleted.
    @Modifying
    @Query("delete from Notification n where n.groupId = :groupId")
    int deleteByGroupId(@Param("groupId") UUID groupId);
}
