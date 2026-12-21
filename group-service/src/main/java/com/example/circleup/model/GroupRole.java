package com.example.circleup.model;

//What a member may do in a group. Each role can also do everything the roles above it can,
//so the order matters: keep MEMBER first and OWNER last.
public enum GroupRole {
    //See the group and leave it
    MEMBER,
    //Also edit the group, see and renew the invite code, and remove members (but not other admins)
    ADMIN,
    //Also delete the group, hand it over and change roles. Every group has exactly one.
    OWNER;

    public boolean isAtLeast(GroupRole other) {
        return compareTo(other) >= 0;
    }
}
