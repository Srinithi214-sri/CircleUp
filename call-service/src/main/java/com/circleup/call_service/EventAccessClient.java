package com.circleup.call_service;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.springframework.grpc.client.ImportGrpcClients;
import org.springframework.grpc.client.interceptor.security.BearerTokenAuthenticationInterceptor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import com.example.event.grpc.EventCallContextReply;
import com.example.event.grpc.EventPollServiceGrpc;
import com.example.event.grpc.GetEventCallContextRequest;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;

/**
 * Fetches event creator, status, groupId, and current YES RSVP user IDs from event-service over gRPC.
 * Never accesses event-service's database.
 */
@Component
@ImportGrpcClients(target = "events", types = EventPollServiceGrpc.EventPollServiceBlockingStub.class)
public class EventAccessClient {
    public record EventCallContext(
            UUID eventId,
            UUID groupId,
            UUID createdByUserId,
            String title,
            String eventStatus,
            Set<UUID> yesUserIds) {
    }

    private final EventPollServiceGrpc.EventPollServiceBlockingStub events;

    public EventAccessClient(EventPollServiceGrpc.EventPollServiceBlockingStub events) {
        this.events = events;
    }

    public EventCallContext getCallContext(UUID eventId, String bearerToken) {
        try {
            EventCallContextReply reply = events
                    .withInterceptors(new BearerTokenAuthenticationInterceptor(bearerToken))
                    .withDeadlineAfter(3, TimeUnit.SECONDS)
                    .getEventCallContext(GetEventCallContextRequest.newBuilder()
                            .setEventId(eventId.toString())
                            .build());
            Set<UUID> yesIds = reply.getYesUserIdsList().stream()
                    .map(UUID::fromString)
                    .collect(Collectors.toSet());
            return new EventCallContext(
                    UUID.fromString(reply.getEventId()),
                    UUID.fromString(reply.getGroupId()),
                    UUID.fromString(reply.getCreatedByUserId()),
                    reply.getTitle(),
                    reply.getEventStatus(),
                    yesIds);
        } catch (StatusRuntimeException e) {
            Status.Code code = e.getStatus().getCode();
            if (code == Status.Code.NOT_FOUND) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Event not found", e);
            }
            if (code == Status.Code.PERMISSION_DENIED) {
                throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                        "Only members of this circle can access this event call", e);
            }
            if (code == Status.Code.UNAUTHENTICATED) {
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required", e);
            }
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Event service is temporarily unavailable", e);
        }
    }
}
