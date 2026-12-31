package com.circleup.expense_service.service;

import java.util.List;
import java.util.UUID;

import com.circleup.expense_service.group.GroupView;
import com.circleup.expense_service.security.Caller;

/** One group with an owner, an admin and two members, plus someone outside it. */
final class AccessTestFixtures {

    static final UUID GROUP = UUID.fromString("0b6f3a52-1d2e-4c3b-8a9f-1e2d3c4b5a69");
    static final UUID OTHER_GROUP = UUID.fromString("5abe8fa7-6273-4b80-9f4e-6d7c8b9a0f1e");

    static final UUID OWNER = UUID.fromString("1c7a4b63-2e3f-4d4c-9b0a-2f3e4d5c6b7a");
    static final UUID ADMIN = UUID.fromString("2d8b5c74-3f40-4e5d-8c1b-3a4f5e6d7c8b");
    static final UUID MEMBER = UUID.fromString("3e9c6d85-4051-4f6e-9d2c-4b5a6f7e8d9c");
    static final UUID OTHER_MEMBER = UUID.fromString("4fad7e96-5162-4a7f-8e3d-5c6b7a8f9e0d");
    static final UUID OUTSIDER = UUID.fromString("6bcf90b8-7384-4c91-8a5f-7e8d9cab1a2f");

    /** Legacy records, from before the group-service integration. */
    static final String LEGACY_GROUP = "group101";

    private AccessTestFixtures() {
    }

    static GroupView group() {
        return new GroupView(GROUP, OWNER, List.of(
                new GroupView.Member(OWNER, "OWNER"),
                new GroupView.Member(ADMIN, "ADMIN"),
                new GroupView.Member(MEMBER, "MEMBER"),
                new GroupView.Member(OTHER_MEMBER, "MEMBER")));
    }

    static Caller caller(UUID userId) {
        return new Caller(userId, "token-of-" + userId);
    }

    static String id(UUID uuid) {
        return uuid.toString();
    }
}
