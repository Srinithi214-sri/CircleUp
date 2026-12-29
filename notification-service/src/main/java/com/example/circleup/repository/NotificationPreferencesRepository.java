package com.example.circleup.repository;

import java.util.Collection;
import java.util.Set;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.example.circleup.model.NotificationPreferences;

public interface NotificationPreferencesRepository extends JpaRepository<NotificationPreferences, UUID> {

    //Which of these users turned this type off: one query, however many members the group has
    @Query("select p.userId from NotificationPreferences p join p.disabledTypes t where t = :type and p.userId in :userIds")
    Set<UUID> findUsersWithTypeDisabled(@Param("type") String type, @Param("userIds") Collection<UUID> userIds);

    @Query("select p.userId from NotificationPreferences p join p.mutedGroupIds g where g = :groupId and p.userId in :userIds")
    Set<UUID> findUsersWhoMuted(@Param("groupId") UUID groupId, @Param("userIds") Collection<UUID> userIds);

    //Native, because JPQL can't delete from a collection table
    @Modifying
    @Query(value = "delete from muted_groups where group_id = :groupId", nativeQuery = true)
    void deleteMutesOfGroup(@Param("groupId") UUID groupId);
}
