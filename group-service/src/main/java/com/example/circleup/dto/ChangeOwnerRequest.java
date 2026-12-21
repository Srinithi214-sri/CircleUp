package com.example.circleup.dto;

import java.util.UUID;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

//What the client sends to hand a group over to someone else
@Data
public class ChangeOwnerRequest {
    @NotNull
    private UUID newOwnerId;
}
