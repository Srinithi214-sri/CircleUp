package com.example.chat.poll;

import java.util.UUID;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.example.chat.message.PollDetailsResponse;
import com.example.chat.security.CurrentUserProvider;

import jakarta.validation.Valid;

@RestController
public class PollController {
    private final EventPollService pollService;
    private final CurrentUserProvider currentUserProvider;

    public PollController(EventPollService pollService, CurrentUserProvider currentUserProvider) {
        this.pollService = pollService;
        this.currentUserProvider = currentUserProvider;
    }

    @PutMapping("/groups/{groupId}/polls/{eventId}/vote")
    public PollDetailsResponse vote(@PathVariable UUID groupId,
                                    @PathVariable UUID eventId,
                                    @Valid @RequestBody PollVoteRequest request) {
        return pollService.vote(groupId, eventId, request.vote(), currentUserProvider.currentUser());
    }
}
