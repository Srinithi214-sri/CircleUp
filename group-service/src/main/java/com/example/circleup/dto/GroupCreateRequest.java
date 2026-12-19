package com.example.circleup.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

//The owner is not part of the request: it is always the logged-in user
@Data
public class GroupCreateRequest {
    @NotBlank
    @Size(max = 100)
    private String groupName;

    @Size(max = 500)
    private String groupDescription;
}
