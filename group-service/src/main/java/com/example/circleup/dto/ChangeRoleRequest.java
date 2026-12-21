package com.example.circleup.dto;

import com.example.circleup.model.GroupRole;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

//What the owner sends to make a member an admin, or an admin a normal member again
@Data
public class ChangeRoleRequest {
    @NotNull
    private GroupRole role;
}
