package com.example.circleup.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.example.circleup.model.GroupInvite;
import com.example.circleup.model.InviteChannel;

public interface GroupInviteRepository extends JpaRepository<GroupInvite, UUID> {

    Optional<GroupInvite> findByTokenHash(String tokenHash);

    Optional<GroupInvite> findByInviteIdAndGroupGroupId(UUID inviteId, UUID groupId);

    //The group's invites nobody has used yet, newest first (expired ones too, so they can be sent again)
    List<GroupInvite> findByGroupGroupIdAndAcceptedAtIsNullOrderByCreatedAtDesc(UUID groupId);

    long countByGroupGroupIdAndAcceptedAtIsNull(UUID groupId);

    //Inviting the same person again replaces their unused invite, so only the newest link works
    void deleteByGroupGroupIdAndChannelAndRecipientAndAcceptedAtIsNull(UUID groupId, InviteChannel channel,
                                                                      String recipient);
}
