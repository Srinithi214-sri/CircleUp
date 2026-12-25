package com.example.circleup.realtime.membership;

import java.util.UUID;

//Asks group-service whether a user is in a group. An interface, so the tests can put a fake in its place.
public interface GroupMembershipClient {

    //token: the user's own login token, which group-service checks like any other caller's.
    //Throws a RuntimeException when group-service cannot be reached or refuses the call.
    boolean isMember(UUID groupId, UUID userId, String token);
}
