package com.example.circleup.dto;

import java.util.UUID;

import lombok.Data;

//What the client sends to hand a group over to someone else
@Data
public class ChangeOwnerRequest {
    private UUID newOwnerId;
}
