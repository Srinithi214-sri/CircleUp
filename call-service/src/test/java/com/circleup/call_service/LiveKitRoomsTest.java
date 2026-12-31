package com.circleup.call_service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;

// What we really send to LiveKit, with a small web server in its place
class LiveKitRoomsTest {

    private final List<String> requests = new ArrayList<>();
    private final List<Object> permissions = new ArrayList<>();
    private int status = 200;
    private String answer = "{}";
    private HttpServer server;
    private LiveKitRooms rooms;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            requests.add(exchange.getRequestURI() + " " + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            try {
                permissions.add(SignedJWT.parse(exchange.getRequestHeaders().getFirst("Authorization").substring(7))
                        .getJWTClaimsSet().getClaim("video"));
            } catch (java.text.ParseException e) {
                throw new IllegalStateException(e);
            }
            byte[] body = answer.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        rooms = new LiveKitRooms(new LiveKitTokens("ws://localhost:" + server.getAddress().getPort(), "key",
                IntegrationTest.SECRET));
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void readsWhoIsInTheRoom() {
        answer = "{\"participants\":[{\"identity\":\"a\",\"state\":\"ACTIVE\"},{\"identity\":\"b\",\"state\":\"DISCONNECTED\"}]}";
        assertThat(rooms.peopleIn("room-1")).containsExactly("a");
    }

    @Test
    void takesSomeoneOutAndClosesTheRoom() {
        UUID user = UUID.randomUUID();
        rooms.remove("room-1", user);
        rooms.close("room-1");

        assertThat(requests.getFirst()).startsWith("/twirp/livekit.RoomService/RemoveParticipant ")
                .contains("\"room\":\"room-1\"", "\"identity\":\"" + user + "\"");
        assertThat(requests.getLast()).isEqualTo("/twirp/livekit.RoomService/DeleteRoom {\"room\":\"room-1\"}");
        assertThat(permissions.getFirst().toString()).contains("roomAdmin=true", "room=room-1");
        assertThat(permissions.getLast().toString()).contains("roomCreate=true");
    }

    @Test
    void aRoomThatIsGoneIsFineButOtherErrorsAreNot() {
        status = 404;
        assertThat(rooms.peopleIn("room-1")).isEmpty();
        rooms.close("room-1");
        rooms.remove("room-1", UUID.randomUUID());

        status = 500;
        assertThatThrownBy(() -> rooms.close("room-1")).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> rooms.peopleIn("room-1")).isInstanceOf(RuntimeException.class);
    }
}
