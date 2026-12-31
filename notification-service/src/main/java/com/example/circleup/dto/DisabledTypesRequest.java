package com.example.circleup.dto;

import java.util.Set;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

//All the types to turn off; the ones left out are turned on
public record DisabledTypesRequest(
        @NotNull Set<@NotNull @Pattern(regexp = "EVENT|EXPENSE|PAYMENT|CHAT|GROUP|CALL",
                message = "must be EVENT, EXPENSE, PAYMENT, CHAT, GROUP or CALL") String> disabledTypes) {
}
