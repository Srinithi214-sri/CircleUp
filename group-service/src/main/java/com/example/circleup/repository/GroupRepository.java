package com.example.circleup.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import com.example.circleup.model.Groups;

//@EntityGraph loads the members together with the group, in one query
public interface GroupRepository extends JpaRepository<Groups, UUID> {

    @Override
    @EntityGraph(attributePaths = "groupMembers")
    List<Groups> findAll();

    @Override
    @EntityGraph(attributePaths = "groupMembers")
    Optional<Groups> findById(UUID groupId);
}
