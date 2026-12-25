package com.circleup.location_service.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.circleup.location_service.dto.LiveLocationResponse;
import com.circleup.location_service.dto.LocationSharingResponse;
import com.circleup.location_service.exception.ActiveSessionExistsException;
import com.circleup.location_service.exception.InvalidLocationRequestException;
import com.circleup.location_service.exception.SessionAlreadyStoppedException;
import com.circleup.location_service.exception.SessionExpiredException;
import com.circleup.location_service.exception.SessionNotFoundException;
import com.circleup.location_service.model.LiveLocation;
import com.circleup.location_service.model.LocationSharingSession;
import com.circleup.location_service.repository.LiveLocationRepository;

// Business rules of live sharing, with the Valkey repository mocked
@ExtendWith(MockitoExtension.class)
class LiveLocationServiceTest {

    private static final UUID USER = UUID.randomUUID();
    private static final UUID GROUP = UUID.randomUUID();
    private static final UUID OTHER_GROUP = UUID.randomUUID();

    @Mock
    private LiveLocationRepository repository;

    @InjectMocks
    private LiveLocationService service;

    @Test
    void startSavesASessionThatExpiresAfterTheChosenDuration() {
        when(repository.saveNewSession(any(), any())).thenReturn(true);

        LocationSharingResponse response = service.startSharing(USER, GROUP, 60);

        ArgumentCaptor<LocationSharingSession> session = ArgumentCaptor.forClass(LocationSharingSession.class);
        verify(repository).saveNewSession(session.capture(), eq(Duration.ofMinutes(60)));
        assertThat(session.getValue().getSessionId()).isNotNull();
        assertThat(Duration.between(session.getValue().getStartedAt(), session.getValue().getExpiresAt()))
                .isEqualTo(Duration.ofMinutes(60));
        assertThat(response.userId()).isEqualTo(USER);
        assertThat(response.groupId()).isEqualTo(GROUP);
        assertThat(response.active()).isTrue();
    }

    @Test
    void startRejectsASecondActiveSessionAndDurationsOutside1To1440() {
        when(repository.saveNewSession(any(), any())).thenReturn(false);
        assertThatThrownBy(() -> service.startSharing(USER, GROUP, 15)).isInstanceOf(ActiveSessionExistsException.class);

        assertThatThrownBy(() -> service.startSharing(USER, GROUP, 0)).isInstanceOf(InvalidLocationRequestException.class);
        assertThatThrownBy(() -> service.startSharing(USER, GROUP, 1441)).isInstanceOf(InvalidLocationRequestException.class);
    }

    @Test
    void updateStoresThePositionOnlyForTheTimeTheSessionHasLeft() {
        Instant expiresAt = Instant.now().plus(Duration.ofMinutes(10));
        when(repository.findSession(GROUP, USER)).thenReturn(Optional.of(session(expiresAt, true)));

        LiveLocationResponse response = service.updateLocation(USER, GROUP, 12.97, 77.59);

        ArgumentCaptor<Duration> ttl = ArgumentCaptor.forClass(Duration.class);
        verify(repository).saveLiveLocation(any(), ttl.capture());
        assertThat(ttl.getValue()).isPositive().isLessThanOrEqualTo(Duration.ofMinutes(10));
        assertThat(response.latitude()).isEqualTo(12.97);
        assertThat(response.longitude()).isEqualTo(77.59);
        assertThat(response.updatedAt()).isNotNull();
    }

    @Test
    void updateIsRejectedWhenStoppedExpiredMissingOrOutOfRange() {
        when(repository.findSession(GROUP, USER)).thenReturn(Optional.empty());
        when(repository.isStopped(GROUP, USER)).thenReturn(true);
        assertThatThrownBy(() -> service.updateLocation(USER, GROUP, 1, 1))
                .isInstanceOf(SessionAlreadyStoppedException.class);

        when(repository.isStopped(GROUP, USER)).thenReturn(false);
        assertThatThrownBy(() -> service.updateLocation(USER, GROUP, 1, 1))
                .isInstanceOf(SessionNotFoundException.class);

        when(repository.findSession(GROUP, USER)).thenReturn(Optional.of(session(Instant.now().minusSeconds(1), true)));
        assertThatThrownBy(() -> service.updateLocation(USER, GROUP, 1, 1))
                .isInstanceOf(SessionExpiredException.class);

        assertThatThrownBy(() -> service.updateLocation(USER, GROUP, 91, 0))
                .isInstanceOf(InvalidLocationRequestException.class);
        assertThatThrownBy(() -> service.updateLocation(USER, GROUP, 0, -181))
                .isInstanceOf(InvalidLocationRequestException.class);

        verify(repository, never()).saveLiveLocation(any(), any());
    }

    @Test
    void stopRemovesTheSessionAndCannotBeRepeated() {
        when(repository.findSession(GROUP, USER))
                .thenReturn(Optional.of(session(Instant.now().plus(Duration.ofMinutes(5)), true)));

        service.stopSharing(USER, GROUP);

        ArgumentCaptor<Duration> markerTtl = ArgumentCaptor.forClass(Duration.class);
        verify(repository).removeSharing(eq(GROUP), eq(USER), markerTtl.capture());
        assertThat(markerTtl.getValue()).isPositive().isLessThanOrEqualTo(Duration.ofMinutes(5));

        when(repository.findSession(GROUP, USER)).thenReturn(Optional.empty());
        when(repository.isStopped(GROUP, USER)).thenReturn(true);
        assertThatThrownBy(() -> service.stopSharing(USER, GROUP)).isInstanceOf(SessionAlreadyStoppedException.class);
    }

    @Test
    void groupLocationsNeverIncludeAnotherGroup() {
        UUID otherUser = UUID.randomUUID();
        when(repository.findActiveMemberIds(eq(GROUP), any())).thenReturn(List.of(USER, otherUser));
        when(repository.findLiveLocations(eq(GROUP), anyList())).thenReturn(List.of(
                new LiveLocation(USER, GROUP, 1, 2, Instant.now()),
                new LiveLocation(otherUser, OTHER_GROUP, 3, 4, Instant.now())));

        List<LiveLocationResponse> locations = service.getActiveGroupLocations(GROUP);

        assertThat(locations).extracting(LiveLocationResponse::userId).containsExactly(USER);
    }

    private static LocationSharingSession session(Instant expiresAt, boolean active) {
        return new LocationSharingSession(UUID.randomUUID(), USER, GROUP, expiresAt.minus(Duration.ofHours(1)), expiresAt, active);
    }
}
