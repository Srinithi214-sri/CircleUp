package com.circleup.call_service;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

// Asks LiveKit who is in a room, and takes people out of it.
@Component
public class LiveKitRooms {

    record Participant(String identity, String state) {
    }

    record ListParticipantsReply(List<Participant> participants) {
    }

    private final LiveKitTokens tokens;
    private final RestClient http;

    public LiveKitRooms(LiveKitTokens tokens) {
        this.tokens = tokens;
        SimpleClientHttpRequestFactory timeouts = new SimpleClientHttpRequestFactory();
        timeouts.setConnectTimeout(Duration.ofSeconds(3));
        timeouts.setReadTimeout(Duration.ofSeconds(3));
        this.http = RestClient.builder().requestFactory(timeouts).build();
    }

    /** The user ids of the people in the room. An empty set when there is no such room (any more). */
    public Set<String> peopleIn(String roomName) {
        try {
            ListParticipantsReply reply = call("ListParticipants", tokens.createForServerRoom(roomName),
                    Map.of("room", roomName)).body(ListParticipantsReply.class);
            if (reply == null || reply.participants() == null) {
                return Set.of();
            }
            return reply.participants().stream()
                    .filter(person -> !"DISCONNECTED".equals(person.state()))
                    .map(Participant::identity)
                    .collect(Collectors.toSet());
        } catch (HttpClientErrorException.NotFound e) {
            return Set.of();
        }
    }

    /** Disconnects one person. Fine if they are not there. */
    public void remove(String roomName, UUID userId) {
        try {
            call("RemoveParticipant", tokens.createForServerRoom(roomName),
                    Map.of("room", roomName, "identity", userId.toString())).toBodilessEntity();
        } catch (HttpClientErrorException.NotFound e) {
            // Already gone
        }
    }

    /** Disconnects everyone and deletes the room. Fine if it does not exist. */
    public void close(String roomName) {
        try {
            call("DeleteRoom", tokens.createForClosingRooms(), Map.of("room", roomName)).toBodilessEntity();
        } catch (HttpClientErrorException.NotFound e) {
            // Already gone
        }
    }

    private RestClient.ResponseSpec call(String method, String token, Map<String, String> body) {
        String url = tokens.url().replaceFirst("^ws", "http").replaceAll("/+$", "")
                + "/twirp/livekit.RoomService/" + method;
        return http.post().uri(url)
                .headers(headers -> headers.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve();
    }
}
