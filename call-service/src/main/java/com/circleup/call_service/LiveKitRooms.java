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

// Asks LiveKit who is in a circle's room. See https://docs.livekit.io/reference/other/roomservice-api/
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

    /** The user ids of everyone in the room; empty when the room is gone. Throws if LiveKit can't answer. */
    public Set<String> peopleIn(UUID groupId) {
        // The same address as for the browsers, but over HTTP: wss://... -> https://...
        String url = tokens.url().replaceFirst("^ws", "http").replaceAll("/+$", "")
                + "/twirp/livekit.RoomService/ListParticipants";
        try {
            ListParticipantsReply reply = http.post().uri(url)
                    .headers(headers -> headers.setBearerAuth(tokens.createForServer(groupId)))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("room", LiveKitTokens.room(groupId)))
                    .retrieve()
                    .body(ListParticipantsReply.class);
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
}
