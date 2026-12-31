package com.example.circleup.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.example.circleup.dto.GroupSummary;
import com.example.circleup.model.Groups;

import jakarta.persistence.LockModeType;

public interface GroupRepository extends JpaRepository<Groups, UUID> {

    //@EntityGraph loads the members together with the group, in one query
    @Override
    @EntityGraph(attributePaths = "members")
    Optional<Groups> findById(UUID groupId);

    //Locks the group's row until the transaction ends (SELECT ... FOR UPDATE), so changes
    //to one group wait for each other: two people cannot both take the last free place, and two
    //handovers cannot leave two owners. Does not load the members: they are read later, under the lock.
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select g from Groups g where g.groupId = :groupId")
    Optional<Groups> findByIdForUpdate(@Param("groupId") UUID groupId);

    //One page of the user's groups, newest first, as short summaries (without the member lists).
    //"select new" fills a GroupSummary straight from the query; size(g.members) counts the members in the database.
    @Query(value = """
            select new com.example.circleup.dto.GroupSummary(
                g.groupId, g.groupName, g.groupDescription, me.role, size(g.members), me.joinedAt)
            from Groups g join g.members me
            where me.userId = :userId
            order by me.joinedAt desc, g.groupId
            """,
            countQuery = "select count(me) from GroupMember me where me.userId = :userId")
    Page<GroupSummary> findSummariesForMember(@Param("userId") UUID userId, Pageable pageable);
}
