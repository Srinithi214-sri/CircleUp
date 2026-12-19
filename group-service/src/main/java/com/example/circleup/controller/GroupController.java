package com.example.circleup.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.example.circleup.dto.ChangeOwnerRequest;
import com.example.circleup.dto.GroupCreateRequest;
import com.example.circleup.model.Groups;
import com.example.circleup.service.GroupService;

import jakarta.validation.Valid;

@RestController
public class GroupController {

    private final GroupService groupService;

    public GroupController(GroupService groupService) {
        this.groupService = groupService;
    }

    //Creating a new group: the logged-in user becomes the owner
    @PostMapping("/groups")
    public Groups addGroup(@AuthenticationPrincipal Jwt jwt,
                           @Valid @RequestBody GroupCreateRequest groupCreateRequest) {
        return groupService.addGroup(groupCreateRequest, currentUserId(jwt));
    }

    //Getting all groups
    @GetMapping("/groups")
    public List<Groups> getAllGroups() {
        return groupService.getAllGroups();
    }

    //Getting a group by its id
    @GetMapping("/groups/{id}")
    public ResponseEntity<Groups> getGroup(@PathVariable UUID id) {
        return groupService.getGroup(id)
                .map(group -> ResponseEntity.ok(group))
                .orElse(ResponseEntity.notFound().build());
    }

    // Deleting a group by its id (only the owner can do this)
    @DeleteMapping("/groups/{id}")
    public ResponseEntity<Void> deleteGroup(@PathVariable UUID id,
                                            @AuthenticationPrincipal Jwt jwt) {
        groupService.deleteGroup(id, currentUserId(jwt));
        return ResponseEntity.noContent().build();
    }

    // Changing the owner of a group (only the current owner can do this)
    @PatchMapping("/groups/{id}/owner")
    public Groups changeOwner(@PathVariable UUID id,
                              @AuthenticationPrincipal Jwt jwt,
                              @RequestBody ChangeOwnerRequest changeOwnerRequest) {
        return groupService.changeOwner(id, currentUserId(jwt), changeOwnerRequest.getNewOwnerId());
    }

    // Joining a group: the logged-in user becomes a member
    @PostMapping("/groups/{id}/members")
    public Groups joinGroup(@PathVariable UUID id,
                            @AuthenticationPrincipal Jwt jwt) {
        return groupService.joinGroup(id, currentUserId(jwt));
    }

    // The id authentication-service put in the token. SecurityConfiguration has already checked it is a UUID.
    private static UUID currentUserId(Jwt jwt) {
        return UUID.fromString(jwt.getClaimAsString("userId"));
    }

}
