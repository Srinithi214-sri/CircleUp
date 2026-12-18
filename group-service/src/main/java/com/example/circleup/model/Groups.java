package com.example.circleup.model;


import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;

import lombok.Data;

@Data
public class Groups {
    private UUID groupId;
    private String groupName;
    private String groupDescription;
    private UUID groupOwnerId;
    private Set<UUID> groupMembers;
    private LocalDate createdAt;
}
