package com.example.chat.websocket;

import jakarta.validation.constraints.NotNull;

/** visible: whether the browser tab is on screen. */
public record PresenceRequest(@NotNull(message = "visible is required") Boolean visible) {
}
