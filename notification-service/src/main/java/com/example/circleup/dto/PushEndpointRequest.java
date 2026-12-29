package com.example.circleup.dto;

import jakarta.validation.constraints.NotBlank;

public record PushEndpointRequest(@NotBlank String endpoint) {
}
