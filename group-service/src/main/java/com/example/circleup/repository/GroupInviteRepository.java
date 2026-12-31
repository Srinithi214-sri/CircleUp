package com.example.circleup.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.example.circleup.model.GroupInvite;
import com.example.circleup.model.InviteChannel;

public interface GroupInviteRepository extends JpaRepository<GroupInvite, UUID> {

    Optional<GroupInvite> findByTokenHash(String tokenHash);

    //Only the group's id, without loading the invite: the group must be locked before the invite is read
    @Query("select i.group.groupId from GroupInvite i where i.tokenHash = :tokenHash")
    Optional<UUID> findGroupIdByTokenHash(@Param("tokenHash") String tokenHash);

    Optional<GroupInvite> findByInviteIdAndGroupGroupId(UUID inviteId, UUID groupId);

    //The group's invites nobody has used yet, newest first (expired ones too, so they can be sent again)
    List<GroupInvite> findByGroupGroupIdAndAcceptedAtIsNullOrderByCreatedAtDesc(UUID groupId);

    //How many people have an unused invite, not counting this one (whose old invite is about to be replaced)
    @Query("""
            select count(i) from GroupInvite i
            where i.group.groupId = :groupId and i.acceptedAt is null
              and not (i.channel = :channel and i.recipient = :recipient)
            """)
    long countOpenInvitesOfOthers(@Param("groupId") UUID groupId, @Param("channel") InviteChannel channel,
                                  @Param("recipient") String recipient);

    //Inviting the same person again replaces their unused invite, so only the newest link works
    @Modifying
    @Query("""
            delete from GroupInvite i
            where i.group.groupId = :groupId and i.channel = :channel and i.recipient = :recipient
              and i.acceptedAt is null and i.inviteId <> :newest and i.createdAt <= :createdAt
            """)
    void deleteOlderInvites(@Param("groupId") UUID groupId, @Param("channel") InviteChannel channel,
                            @Param("recipient") String recipient, @Param("newest") UUID newest,
                            @Param("createdAt") Instant createdAt);

    //When someone is removed or is no longer an admin, the links they made stop working
    @Modifying
    @Query("delete from GroupInvite i where i.group.groupId = :groupId and i.invitedBy = :userId and i.acceptedAt is null")
    void deleteOpenInvitesFrom(@Param("groupId") UUID groupId, @Param("userId") UUID userId);

    //Invites that stopped working (used or expired) before the given moment
    @Modifying
    @Query("delete from GroupInvite i where i.expiresAt < :before or i.acceptedAt < :before")
    int deleteOldInvites(@Param("before") Instant before);
}
