package com.example.chat.message;

public record PollCountsResponse(long yes, long no, long maybe, long total) {
    public static PollCountsResponse empty() {
        return new PollCountsResponse(0, 0, 0, 0);
    }
}
