package com.circleup.location_service.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;

class LocationRequestValidationTest {

    private static final UUID GROUP = UUID.randomUUID();

    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void createValidator() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void closeValidator() {
        factory.close();
    }

    @Test
    void acceptsTheCoordinateLimits() {
        assertThat(validator.validate(new UpdateLiveLocationRequest(GROUP, 90.0, 180.0))).isEmpty();
        assertThat(validator.validate(new CreateLocationPinRequest(GROUP, -90.0, -180.0))).isEmpty();
    }

    @Test
    void rejectsLatitudeOutsideMinus90To90() {
        assertThat(invalidFields(new UpdateLiveLocationRequest(GROUP, 90.1, 0.0))).containsExactly("latitude");
        assertThat(invalidFields(new CreateLocationPinRequest(GROUP, -90.1, 0.0))).containsExactly("latitude");
    }

    @Test
    void rejectsLongitudeOutsideMinus180To180() {
        assertThat(invalidFields(new UpdateLiveLocationRequest(GROUP, 0.0, 180.1))).containsExactly("longitude");
        assertThat(invalidFields(new CreateLocationPinRequest(GROUP, 0.0, -180.1))).containsExactly("longitude");
    }

    @Test
    void rejectsMissingValues() {
        assertThat(invalidFields(new CreateLocationPinRequest(null, null, null)))
                .containsExactlyInAnyOrder("groupId", "latitude", "longitude");
        assertThat(invalidFields(new StartLocationSharingRequest(null, null)))
                .containsExactlyInAnyOrder("groupId", "durationMinutes");
    }

    @Test
    void rejectsSharingDurationOutside1To1440Minutes() {
        assertThat(invalidFields(new StartLocationSharingRequest(GROUP, 0))).containsExactly("durationMinutes");
        assertThat(invalidFields(new StartLocationSharingRequest(GROUP, 1441))).containsExactly("durationMinutes");
        assertThat(validator.validate(new StartLocationSharingRequest(GROUP, 60))).isEmpty();
    }

    private <T> Set<String> invalidFields(T request) {
        return validator.validate(request).stream()
                .map(violation -> violation.getPropertyPath().toString())
                .collect(Collectors.toSet());
    }
}
