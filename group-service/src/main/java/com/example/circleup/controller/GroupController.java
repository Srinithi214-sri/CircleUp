package com.example.circleup.controller;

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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.example.circleup.dto.ChangeOwnerRequest;
import com.example.circleup.dto.ChangeRoleRequest;
import com.example.circleup.dto.GroupCreateRequest;
import com.example.circleup.dto.GroupResponse;
import com.example.circleup.dto.GroupSummary;
import com.example.circleup.dto.GroupUpdateRequest;
import com.example.circleup.dto.InviteCodeResponse;
import com.example.circleup.dto.JoinGroupRequest;
import com.example.circleup.dto.PageResponse;
import com.example.circleup.service.GroupService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

//Every method gets the caller from their token (@AuthenticationPrincipal Jwt), never from the request body,
//so nobody can act as someone else. Who may do what is checked in GroupService.
@RestController
public class GroupController {

    private final GroupService groupService;

    public GroupController(GroupService groupService) {
        this.groupService = groupService;
    }

    //Creating a new group: the logged-in user becomes the owner
    @PostMapping("/groups")
    public GroupResponse addGroup(@AuthenticationPrincipal Jwt jwt,
                                  @Valid @RequestBody GroupCreateRequest groupCreateRequest) {
        return GroupResponse.from(groupService.addGroup(groupCreateRequest, currentUserId(jwt), currentName(jwt)));
    }

    //Getting the groups the logged-in user is a member of, one page at a time: GET /groups?page=0&size=20
    //@Min/@Max are checked by Spring before the method runs; a wrong value gives 400
    @GetMapping("/groups")
    public PageResponse<GroupSummary> getMyGroups(@AuthenticationPrincipal Jwt jwt,
                                                  @RequestParam(defaultValue = "0") @Min(0) int page,
                                                  @RequestParam(defaultValue = "20") @Min(1) @Max(50) int size) {
        return PageResponse.from(groupService.getMyGroups(currentUserId(jwt), page, size));
    }

    //Getting a group by its id (members only: anyone else gets 404)
    @GetMapping("/groups/{id}")
    public GroupResponse getGroup(@PathVariable UUID id,
                                  @AuthenticationPrincipal Jwt jwt) {
        return GroupResponse.from(groupService.getGroupForMember(id, currentUserId(jwt)));
    }

    //Editing the name or description (owner and admins)
    @PatchMapping("/groups/{id}")
    public GroupResponse updateGroup(@PathVariable UUID id,
                                     @AuthenticationPrincipal Jwt jwt,
                                     @Valid @RequestBody GroupUpdateRequest groupUpdateRequest) {
        return GroupResponse.from(groupService.updateGroup(id, currentUserId(jwt), groupUpdateRequest));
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
    public GroupResponse changeOwner(@PathVariable UUID id,
                                     @AuthenticationPrincipal Jwt jwt,
                                     @Valid @RequestBody ChangeOwnerRequest changeOwnerRequest) {
        return GroupResponse.from(
                groupService.changeOwner(id, currentUserId(jwt), changeOwnerRequest.getNewOwnerId()));
    }

    // Joining a group with the invite code someone shared
    @PostMapping("/groups/join")
    public GroupResponse joinGroup(@AuthenticationPrincipal Jwt jwt,
                                   @Valid @RequestBody JoinGroupRequest joinGroupRequest) {
        return GroupResponse.from(
                groupService.joinGroup(joinGroupRequest.getInviteCode(), currentUserId(jwt), currentName(jwt)));
    }

    // Seeing the invite code (owner and admins)
    @GetMapping("/groups/{id}/invite")
    public InviteCodeResponse getInviteCode(@PathVariable UUID id,
                                            @AuthenticationPrincipal Jwt jwt) {
        return new InviteCodeResponse(groupService.getInviteCode(id, currentUserId(jwt)));
    }

    // Making a new invite code; the old one stops working (owner and admins)
    @PostMapping("/groups/{id}/invite")
    public InviteCodeResponse renewInviteCode(@PathVariable UUID id,
                                              @AuthenticationPrincipal Jwt jwt) {
        return new InviteCodeResponse(groupService.renewInviteCode(id, currentUserId(jwt)));
    }

    // Making a member an admin or a normal member (only the owner can do this)
    @PatchMapping("/groups/{id}/members/{userId}")
    public GroupResponse changeRole(@PathVariable UUID id,
                                    @PathVariable UUID userId,
                                    @AuthenticationPrincipal Jwt jwt,
                                    @Valid @RequestBody ChangeRoleRequest changeRoleRequest) {
        return GroupResponse.from(
                groupService.changeRole(id, currentUserId(jwt), userId, changeRoleRequest.getRole()));
    }

    // Leaving a group (userId is your own id), or removing someone else (owner, or an admin removing a member)
    @DeleteMapping("/groups/{id}/members/{userId}")
    public ResponseEntity<Void> removeMember(@PathVariable UUID id,
                                             @PathVariable UUID userId,
                                             @AuthenticationPrincipal Jwt jwt) {
        groupService.removeMember(id, currentUserId(jwt), userId);
        return ResponseEntity.noContent().build();
    }

    // The id authentication-service put in the token. SecurityConfiguration has already checked it is a UUID.
    private static UUID currentUserId(Jwt jwt) {
        return UUID.fromString(jwt.getClaimAsString("userId"));
    }

    // The name authentication-service put in the token (null in tokens made before it added names)
    private static String currentName(Jwt jwt) {
        return jwt.getClaimAsString("name");
    }
}
