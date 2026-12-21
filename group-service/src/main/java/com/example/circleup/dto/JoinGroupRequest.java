package com.example.circleup.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

//What the client sends to join a group: the code the owner or an admin shared with them
@Data
public class JoinGroupRequest {
    @NotBlank
    @Size(max = 20)
    private String inviteCode;
}
