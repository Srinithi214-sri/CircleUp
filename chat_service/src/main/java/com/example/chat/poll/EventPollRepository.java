package com.example.chat.poll;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

public interface EventPollRepository extends JpaRepository<EventPoll, UUID> {
    List<EventPoll> findByEventIdIn(Collection<UUID> eventIds);
}
