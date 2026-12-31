package com.example.chat.receipt;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ChatGroupReadStateRepository extends JpaRepository<ChatGroupReadState, ChatGroupReadStateId> {
    List<ChatGroupReadState> findByGroupId(UUID groupId);

    List<ChatGroupReadState> findByUserIdAndGroupIdIn(UUID userId, Collection<UUID> groupIds);
}
