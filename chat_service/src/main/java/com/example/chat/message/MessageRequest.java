package com.example.chat.message;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** The sender identity is intentionally absent; it always comes from the authenticated principal. */
public record MessageRequest(
        @NotBlank(message = "Message content must not be empty")
        @Size(max = 5000, message = "Message content is too long")
        String content) {
}
