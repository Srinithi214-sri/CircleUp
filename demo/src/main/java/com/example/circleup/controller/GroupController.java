package com.example.circleup.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.example.circleup.dto.ChangeOwnerRequest;
import com.example.circleup.dto.GroupCreateRequest;
import com.example.circleup.model.Groups;
import com.example.circleup.service.GroupService;



@RestController
public class GroupController {

    private final GroupService groupService;

    public GroupController(GroupService groupService) {
        this.groupService = groupService;
    }

    //Creating a new group
    @PostMapping("/groups")
    public Groups addGroup(@RequestBody GroupCreateRequest groupCreateRequest) {
        return groupService.addGroup(groupCreateRequest);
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

    // Deleting a group by its id
    // TODO: change once auth-service is done
    @DeleteMapping("/groups/{id}")
    public ResponseEntity<Void> deleteGroup(@PathVariable UUID id,
                                            @RequestHeader("Owner-User-Id") UUID requesterId) {
        groupService.deleteGroup(id, requesterId);
        return ResponseEntity.noContent().build();
    }

    // Changing the owner of a group (only the current owner can do this)
    // TODO: change once auth-service is done
    @PatchMapping("/groups/{id}/owner")
    public Groups changeOwner(@PathVariable UUID id,
                              @RequestHeader("Owner-User-Id") UUID requesterId,
                              @RequestBody ChangeOwnerRequest changeOwnerRequest) {
        return groupService.changeOwner(id, requesterId, changeOwnerRequest.getNewOwnerId());
    }

    // Joining a group: the user in the header becomes a member
    // TODO: change once auth-service is done
    @PostMapping("/groups/{id}/members")
    public Groups joinGroup(@PathVariable UUID id,
                            @RequestHeader("User-Id") UUID userId) {
        return groupService.joinGroup(id, userId);
    }

}
