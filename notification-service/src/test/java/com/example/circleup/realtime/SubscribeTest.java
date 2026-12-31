package com.example.circleup.realtime;

import static com.example.circleup.realtime.TestConnection.assertNothingArrives;
import static com.example.circleup.realtime.TestConnection.receiveWhileRepeating;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;

import org.junit.jupiter.api.Test;

import io.grpc.Status;

//SUBSCRIBE: group topics only for members, private queues for yourself, nothing else
class SubscribeTest extends RealtimeTest {

    private final UUID groupId = UUID.randomUUID();
    private final UUID member = UUID.randomUUID();
    private final UUID stranger = UUID.randomUUID();

    @Test
    void aMemberReceivesTheirGroupsMessages() {
        when(groups.isMember(eq(groupId), eq(member), anyString())).thenReturn(true);
        TestConnection connection = connected(member);

        BlockingQueue<Map<String, Object>> received = connection.subscribe("/topic/groups/" + groupId);

        Map<String, Object> message = receiveWhileRepeating(
                () -> publishRealtimeEvent("CHAT_MESSAGE", "group:" + groupId, "{\"text\":\"hi\"}"), received);
        assertThat(message).containsEntry("type", "CHAT_MESSAGE")
                .containsEntry("payload", Map.of("text", "hi"));
    }

    @Test
    void groupServiceGetsTheMembersOwnToken() {
        when(groups.isMember(any(), any(), anyString())).thenReturn(true);
        String token = token(member);

        receiveWhileRepeating(() -> publishRealtimeEvent("PING", "group:" + groupId, "{}"),
                connect(token).subscribe("/topic/groups/" + groupId));

        verify(groups).isMember(groupId, member, token);
    }

    @Test
    void aNonMemberIsRefusedAndStaysConnected() throws Exception {
        when(groups.isMember(eq(groupId), eq(stranger), anyString())).thenReturn(false);
        TestConnection connection = connected(stranger);

        Map<String, Object> problem = connection.refusedSubscription("/topic/groups/" + groupId);

        assertThat(problem)
                .containsEntry("status", 403)
                .containsEntry("detail", "You're not a member of this group.")
                .containsEntry("instance", "/topic/groups/" + groupId);
        //Nothing from the group arrives, and the connection still works for everything else
        BlockingQueue<Map<String, Object>> updates = connection.subscribe("/user/queue/updates");
        receiveWhileRepeating(() -> publishRealtimeEvent("PING", "user:" + stranger, "{}"), updates);
        assertThat(connection.session().isConnected()).isTrue();
    }

    @Test
    void aNonMemberGetsNoGroupMessages() throws Exception {
        when(groups.isMember(eq(groupId), eq(stranger), anyString())).thenReturn(false);
        when(groups.isMember(eq(groupId), eq(member), anyString())).thenReturn(true);
        TestConnection strangerConnection = connected(stranger);
        strangerConnection.refusedSubscription("/topic/groups/" + groupId);
        BlockingQueue<Map<String, Object>> strangers = strangerConnection.subscribe("/topic/groups/" + groupId);
        //A member's subscription shows when the group's messages are flowing
        receiveWhileRepeating(() -> publishRealtimeEvent("PING", "group:" + groupId, "{}"),
                connected(member).subscribe("/topic/groups/" + groupId));

        assertNothingArrives(strangers);
    }

    @Test
    void refusesWhenGroupServiceCannotBeAsked() {
        when(groups.isMember(any(), any(), anyString())).thenThrow(Status.UNAVAILABLE.asRuntimeException());

        Map<String, Object> problem = connected(member).refusedSubscription("/topic/groups/" + groupId);

        assertThat(problem).containsEntry("status", 503);
        assertThat((String) problem.get("detail")).contains("can't be checked right now");
    }

    @Test
    void remembersAYesForAWhile() {
        when(groups.isMember(eq(groupId), eq(member), anyString())).thenReturn(true);
        TestConnection first = connected(member);
        receiveWhileRepeating(() -> publishRealtimeEvent("PING", "group:" + groupId, "{}"),
                first.subscribe("/topic/groups/" + groupId));
        TestConnection second = connected(member);
        receiveWhileRepeating(() -> publishRealtimeEvent("PING", "group:" + groupId, "{}"),
                second.subscribe("/topic/groups/" + groupId));

        verify(groups, times(1)).isMember(eq(groupId), eq(member), anyString());
    }

    @Test
    void forgetsMembershipsOfADeletedGroup() {
        when(groups.isMember(eq(groupId), eq(member), anyString())).thenReturn(true);
        TestConnection connection = connected(member);
        receiveWhileRepeating(() -> publishRealtimeEvent("PING", "group:" + groupId, "{}"),
                connection.subscribe("/topic/groups/" + groupId));

        groupEvents.onMessage(record("circleup:group-events",
                Map.of("type", "GROUP_DELETED", "groupId", groupId.toString())));
        when(groups.isMember(eq(groupId), eq(member), anyString())).thenReturn(false);

        assertThat(connected(member).refusedSubscription("/topic/groups/" + groupId))
                .containsEntry("detail", "You're not a member of this group.");
    }

    @Test
    void aRemovedMemberStopsReceivingTheGroupsMessages() throws Exception {
        when(groups.isMember(eq(groupId), eq(member), anyString())).thenReturn(true);
        TestConnection connection = connected(member);
        BlockingQueue<Map<String, Object>> updates = connection.subscribe("/user/queue/updates");
        BlockingQueue<Map<String, Object>> groupMessages = connection.subscribe("/topic/groups/" + groupId);
        receiveWhileRepeating(() -> publishRealtimeEvent("PING", "group:" + groupId, "{}"), groupMessages);

        groupEvents.onMessage(record("circleup:group-events", Map.of("type", "MEMBER_REMOVED",
                "groupId", groupId.toString(), "userId", member.toString())));

        Map<String, Object> notice = updates.poll(5, java.util.concurrent.TimeUnit.SECONDS);
        assertThat(notice).containsEntry("type", "GROUP_ACCESS_ENDED")
                .containsEntry("payload", Map.of("groupId", groupId.toString()));
        groupMessages.clear();
        publishRealtimeEvent("CHAT_MESSAGE", "group:" + groupId, "{\"text\":\"secret\"}");
        assertNothingArrives(groupMessages);
    }

    //The circles screen only listens to its private queue, never to the group's topic, and must still be told
    @Test
    void aRemovedMemberIsToldEvenWithoutSubscribingToTheGroup() throws Exception {
        TestConnection connection = connected(member);
        BlockingQueue<Map<String, Object>> updates = connection.subscribe("/user/queue/updates");
        receiveWhileRepeating(() -> publishRealtimeEvent("PING", "user:" + member, "{}"), updates);
        updates.clear();

        groupEvents.onMessage(record("circleup:group-events", Map.of("type", "MEMBER_REMOVED",
                "groupId", groupId.toString(), "userId", member.toString())));

        Map<String, Object> notice = updates.poll(5, java.util.concurrent.TimeUnit.SECONDS);
        assertThat(notice).containsEntry("type", "GROUP_ACCESS_ENDED")
                .containsEntry("payload", Map.of("groupId", groupId.toString()));
    }

    @Test
    void otherMembersAreNotToldWhenSomeoneIsRemoved() throws Exception {
        TestConnection connection = connected(member);
        BlockingQueue<Map<String, Object>> updates = connection.subscribe("/user/queue/updates");
        receiveWhileRepeating(() -> publishRealtimeEvent("PING", "user:" + member, "{}"), updates);
        updates.clear();

        groupEvents.onMessage(record("circleup:group-events", Map.of("type", "MEMBER_REMOVED",
                "groupId", groupId.toString(), "userId", stranger.toString())));

        assertNothingArrives(updates);
    }

    @Test
    void refusesOtherDestinations() {
        Map<String, Object> problem = connected(member).refusedSubscription("/topic/everything");

        assertThat((String) problem.get("detail")).contains("You can't subscribe to /topic/everything");
        verify(groups, times(0)).isMember(any(), any(), anyString());
    }

    @Test
    void refusesGroupIdsThatAreNotLowercaseUuids() {
        Map<String, Object> problem = connected(member)
                .refusedSubscription("/topic/groups/" + groupId.toString().toUpperCase());

        assertThat((String) problem.get("detail")).contains("You can't subscribe to");
    }

    @Test
    void browsersCannotSendStraightToAGroupTopic() throws Exception {
        TestConnection connection = connected(member);

        connection.send("/topic/groups/" + groupId, Map.of("text", "spoofed"));

        //Misuse ends the connection: an ERROR frame, then Spring closes it
        assertThat(connection.awaitError()).contains("You can't send messages over this connection");
        assertThat(connection.closed.get(5, java.util.concurrent.TimeUnit.SECONDS)).isNotNull();
    }
}
