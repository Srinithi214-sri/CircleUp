package com.circleup.location_service.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.circleup.location_service.dto.LocationPinResponse;
import com.circleup.location_service.exception.InvalidLocationRequestException;
import com.circleup.location_service.model.OneTimeLocationPin;
import com.circleup.location_service.repository.LocationPinRepository;

// Business rules of one-time pins, with the Valkey repository mocked
@ExtendWith(MockitoExtension.class)
class LocationPinServiceTest {

    private static final UUID USER = UUID.randomUUID();
    private static final UUID GROUP = UUID.randomUUID();

    @Mock
    private LocationPinRepository repository;

    @InjectMocks
    private LocationPinService service;

    @Test
    void removedMembersPinsAreDeletedThroughTheRepository() {
        Instant removedAt = Instant.now();
        when(repository.deleteUserPins(GROUP, USER, removedAt)).thenReturn(2);

        assertThat(service.removePinsOfRemovedMember(GROUP, USER, removedAt)).isEqualTo(2);
    }

    @Test
    void createSavesAFixedPinThatExpiresExactly24HoursLater() {
        LocationPinResponse response = service.createPin(USER, GROUP, 12.97, 77.59);

        ArgumentCaptor<OneTimeLocationPin> saved = ArgumentCaptor.forClass(OneTimeLocationPin.class);
        verify(repository).save(saved.capture());
        OneTimeLocationPin pin = saved.getValue();
        assertThat(pin.getPinId()).isNotNull();
        assertThat(pin.getUserId()).isEqualTo(USER);
        assertThat(pin.getGroupId()).isEqualTo(GROUP);
        assertThat(pin.getLatitude()).isEqualTo(12.97);
        assertThat(pin.getLongitude()).isEqualTo(77.59);
        assertThat(Duration.between(pin.getCreatedAt(), pin.getExpiresAt())).isEqualTo(Duration.ofHours(24));
        assertThat(response.pinId()).isEqualTo(pin.getPinId());
        assertThat(response.expiresAt()).isEqualTo(pin.getExpiresAt());
    }

    @Test
    void createRejectsInvalidCoordinates() {
        assertThatThrownBy(() -> service.createPin(USER, GROUP, -90.5, 0)).isInstanceOf(InvalidLocationRequestException.class);
        assertThatThrownBy(() -> service.createPin(USER, GROUP, 0, 180.5)).isInstanceOf(InvalidLocationRequestException.class);
        verify(repository, never()).save(any());
    }

    @Test
    void activePinsExcludeExpiredPinsAndOtherGroups() {
        Instant now = Instant.now();
        OneTimeLocationPin active = pin(GROUP, now.plus(Duration.ofHours(1)));
        OneTimeLocationPin expired = pin(GROUP, now.minusSeconds(1));
        OneTimeLocationPin otherGroup = pin(UUID.randomUUID(), now.plus(Duration.ofHours(1)));
        when(repository.findActivePins(eq(GROUP), any())).thenReturn(List.of(active, expired, otherGroup));

        assertThat(service.getActivePins(GROUP)).extracting(LocationPinResponse::pinId).containsExactly(active.getPinId());
    }

    private static OneTimeLocationPin pin(UUID groupId, Instant expiresAt) {
        return new OneTimeLocationPin(UUID.randomUUID(), USER, groupId, 1, 2, expiresAt.minus(Duration.ofHours(24)), expiresAt);
    }
}
