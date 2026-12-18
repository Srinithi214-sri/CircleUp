package com.example.circleup.dto;

import java.util.UUID;

import lombok.Data;

@Data
public class GroupCreateRequest {
    private String groupName;
    private String groupDescription;
    private UUID groupOwnerId;
}

