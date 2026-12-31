package com.example.chat.poll;

import jakarta.validation.constraints.NotBlank;

public record PollVoteRequest(@NotBlank(message = "Vote must be YES, NO, or MAYBE") String vote) {
}
