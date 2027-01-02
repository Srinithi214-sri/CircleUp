package com.circleup.call_service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.postgresql.PostgreSQLContainer;

// The whole service with a real, throwaway PostgreSQL (needs Docker). The other services, Valkey and LiveKit
// are pretended. The background jobs are off: tests call them when they want them.
@SpringBootTest(properties = {
        "call.scheduler.enabled=false",
        "call.group-events.enabled=false",
        "livekit.url=wss://test.livekit.cloud",
        "livekit.api-key=test-key",
        "livekit.api-secret=" + IntegrationTest.SECRET
})
@AutoConfigureMockMvc
abstract class IntegrationTest {

    static final String SECRET = "a-test-secret-that-is-at-least-32-bytes";
    static final String BEARER = "token";

    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    static {
        POSTGRES.start();
    }

    @Autowired
    MockMvc mvc;
    @Autowired
    CallService callService;
    @Autowired
    CallStore store;
    @Autowired
    CallRecordRepository calls;
    @Autowired
    CallParticipantRepository participants;
    @Autowired
    JdbcTemplate jdbc;

    @MockitoBean
    GroupMembershipClient groups;
    @MockitoBean
    EventAccessClient eventAccess;
    @MockitoBean
    CallEvents events;
    @MockitoBean
    LiveKitRooms rooms;

    final UUID group = UUID.randomUUID();
    final UUID event = UUID.randomUUID();
    final UUID asha = UUID.randomUUID();
    final UUID ravi = UUID.randomUUID();
    final UUID meera = UUID.randomUUID();

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry registry) {
        TestJwt.registerPublicKey(registry);
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @BeforeEach
    void aCircleOfThree() {
        jdbc.update("delete from calls");
        for (UUID member : List.of(asha, ravi, meera, TestJwt.USER_ID)) {
            when(groups.isMember(eq(group), eq(member), any())).thenReturn(true);
        }
        when(groups.members(eq(group), any())).thenReturn(List.of(asha, ravi, meera));
        inRoom();
    }

    /** Who LiveKit says is in the room. */
    void inRoom(UUID... people) {
        when(rooms.peopleIn(anyString())).thenReturn(
                Arrays.stream(people).map(UUID::toString).collect(Collectors.toSet()));
    }

    /** An event by asha, to which these people said YES. */
    void eventWithYesFrom(UUID... yes) {
        when(eventAccess.getCallContext(eq(event), any())).thenReturn(
                new EventAccessClient.EventCallContext(event, group, asha, "Dinner", "SCHEDULED", Set.of(yes)));
    }

    /** As if everybody's 20 seconds to appear in the room are over. */
    void timeToConnectIsOver() {
        jdbc.update("update call_participants set connecting_until = now() - interval '1 second'");
    }

    CallRecord call(UUID callId) {
        return calls.findById(callId).orElseThrow();
    }

    String statusOf(UUID callId, UUID userId) {
        return participants.findById(new CallParticipantId(callId, userId)).orElseThrow().getStatus();
    }
}
