package com.circleup.location_service.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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

// Business rules of live sharing, with the Valkey repository mocked (its Lua scripts are tested in LiveLocationRepositoryTest)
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
    void removedMembersSessionStartedBeforeTheRemovalIsStopped() {
        LocationSharingSession session = activeSession(Instant.now().minusSeconds(60));
        when(repository.findSession(GROUP, USER)).thenReturn(Optional.of(session));
        when(repository.removeSharing(session)).thenReturn(true);

        assertThat(service.endSharingOfRemovedMember(GROUP, USER, Instant.now())).isTrue();
        verify(repository).removeSharing(session);
    }

    @Test
    void removedMemberWithoutASessionOrWithALaterSessionIsLeftAlone() {
        Instant removedAt = Instant.now();
        when(repository.findSession(GROUP, USER)).thenReturn(Optional.empty());
        assertThat(service.endSharingOfRemovedMember(GROUP, USER, removedAt)).isFalse();

        // Started after the removal: the member rejoined, so an old or repeated event must not stop it
        when(repository.findSession(GROUP, USER)).thenReturn(Optional.of(activeSession(removedAt.plusSeconds(5))));
        assertThat(service.endSharingOfRemovedMember(GROUP, USER, removedAt)).isFalse();

        verify(repository, never()).removeSharing(any());
    }

    @Test
    void removedMembersSessionIsReadAgainWhenItChangedBeforeTheStop() {
        LocationSharingSession first = activeSession(Instant.now().minusSeconds(60));
        LocationSharingSession second = activeSession(Instant.now().minusSeconds(30));
        when(repository.findSession(GROUP, USER)).thenReturn(Optional.of(first), Optional.of(second));
        when(repository.removeSharing(first)).thenReturn(false);
        when(repository.removeSharing(second)).thenReturn(true);

        assertThat(service.endSharingOfRemovedMember(GROUP, USER, Instant.now())).isTrue();
    }

    private static LocationSharingSession activeSession(Instant startedAt) {
        return new LocationSharingSession(UUID.randomUUID(), USER, GROUP, startedAt, startedAt.plusSeconds(3600), true);
    }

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
    void updateSavesThePositionForTheSessionAndReturnsItsExpiry() {
        LocationSharingSession session = session(Instant.now().plus(Duration.ofMinutes(10)));
        when(repository.findSession(GROUP, USER)).thenReturn(Optional.of(session));
        when(repository.saveLiveLocation(eq(session), any())).thenReturn(true);

        LiveLocationResponse response = service.updateLocation(USER, GROUP, 12.97, 77.59);

        ArgumentCaptor<LiveLocation> saved = ArgumentCaptor.forClass(LiveLocation.class);
        verify(repository).saveLiveLocation(eq(session), saved.capture());
        assertThat(saved.getValue().getLatitude()).isEqualTo(12.97);
        assertThat(saved.getValue().getLongitude()).isEqualTo(77.59);
        assertThat(response.latitude()).isEqualTo(12.97);
        assertThat(response.longitude()).isEqualTo(77.59);
        assertThat(response.updatedAt()).isEqualTo(saved.getValue().getUpdatedAt());
        assertThat(response.expiresAt()).isEqualTo(session.getExpiresAt());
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

        when(repository.findSession(GROUP, USER)).thenReturn(Optional.of(session(Instant.now().minusSeconds(1))));
        assertThatThrownBy(() -> service.updateLocation(USER, GROUP, 1, 1))
                .isInstanceOf(SessionExpiredException.class);

        assertThatThrownBy(() -> service.updateLocation(USER, GROUP, 91, 0))
                .isInstanceOf(InvalidLocationRequestException.class);
        assertThatThrownBy(() -> service.updateLocation(USER, GROUP, 0, -181))
                .isInstanceOf(InvalidLocationRequestException.class);

        verify(repository, never()).saveLiveLocation(any(), any());
    }

    @Test
    void anUpdateThatLosesTheRaceWithAStopGets409() {
        // The session was read, then stopped before the save: the script refuses, and the re-read finds it stopped
        when(repository.findSession(GROUP, USER))
                .thenReturn(Optional.of(session(Instant.now().plus(Duration.ofMinutes(5)))))
                .thenReturn(Optional.empty());
        when(repository.saveLiveLocation(any(), any())).thenReturn(false);
        when(repository.isStopped(GROUP, USER)).thenReturn(true);

        assertThatThrownBy(() -> service.updateLocation(USER, GROUP, 1, 1))
                .isInstanceOf(SessionAlreadyStoppedException.class);
        verify(repository, times(1)).saveLiveLocation(any(), any());
    }

    @Test
    void anUpdateForAReplacedSessionGoesToTheNewSession() {
        // Stopped and started again between the read and the save: the position goes to the new session
        LocationSharingSession old = session(Instant.now().plus(Duration.ofMinutes(5)));
        LocationSharingSession current = session(Instant.now().plus(Duration.ofMinutes(30)));
        when(repository.findSession(GROUP, USER)).thenReturn(Optional.of(old)).thenReturn(Optional.of(current));
        when(repository.saveLiveLocation(eq(old), any())).thenReturn(false);
        when(repository.saveLiveLocation(eq(current), any())).thenReturn(true);

        LiveLocationResponse response = service.updateLocation(USER, GROUP, 1, 1);

        assertThat(response.expiresAt()).isEqualTo(current.getExpiresAt());
    }

    @Test
    void anUpdateGivesUpAfterTwoRefusedSaves() {
        when(repository.findSession(GROUP, USER))
                .thenReturn(Optional.of(session(Instant.now().plus(Duration.ofMinutes(5)))));
        when(repository.saveLiveLocation(any(), any())).thenReturn(false);

        assertThatThrownBy(() -> service.updateLocation(USER, GROUP, 1, 1))
                .isInstanceOf(SessionNotFoundException.class);
        verify(repository, times(2)).saveLiveLocation(any(), any());
    }

    @Test
    void stopRemovesTheSessionAndCannotBeRepeated() {
        LocationSharingSession session = session(Instant.now().plus(Duration.ofMinutes(5)));
        when(repository.findSession(GROUP, USER)).thenReturn(Optional.of(session));
        when(repository.removeSharing(session)).thenReturn(true);

        service.stopSharing(USER, GROUP);

        verify(repository).removeSharing(session);

        when(repository.findSession(GROUP, USER)).thenReturn(Optional.empty());
        when(repository.isStopped(GROUP, USER)).thenReturn(true);
        assertThatThrownBy(() -> service.stopSharing(USER, GROUP)).isInstanceOf(SessionAlreadyStoppedException.class);
    }

    @Test
    void twoStopsAtOnceGiveOneStopAndOne409() {
        // The other stop removed the session after this one read it
        when(repository.findSession(GROUP, USER))
                .thenReturn(Optional.of(session(Instant.now().plus(Duration.ofMinutes(5)))))
                .thenReturn(Optional.empty());
        when(repository.removeSharing(any())).thenReturn(false);
        when(repository.isStopped(GROUP, USER)).thenReturn(true);

        assertThatThrownBy(() -> service.stopSharing(USER, GROUP)).isInstanceOf(SessionAlreadyStoppedException.class);
    }

    @Test
    void groupLocationsCarryTheirSessionExpiryAndNeverIncludeAnotherGroup() {
        UUID otherUser = UUID.randomUUID();
        Instant userExpiry = Instant.now().plus(Duration.ofMinutes(15)).truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
        Map<UUID, Instant> expiries = new LinkedHashMap<>();
        expiries.put(USER, userExpiry);
        expiries.put(otherUser, userExpiry.plusSeconds(60));
        when(repository.findActiveSessionExpiries(eq(GROUP), any())).thenReturn(expiries);
        when(repository.findLiveLocations(eq(GROUP), eq(expiries.keySet()))).thenReturn(List.of(
                new LiveLocation(USER, GROUP, 1, 2, Instant.now()),
                new LiveLocation(otherUser, OTHER_GROUP, 3, 4, Instant.now())));

        List<LiveLocationResponse> locations = service.getActiveGroupLocations(GROUP);

        assertThat(locations).extracting(LiveLocationResponse::userId).containsExactly(USER);
        assertThat(locations).extracting(LiveLocationResponse::expiresAt).containsExactly(userExpiry);
    }

    private static LocationSharingSession session(Instant expiresAt) {
        return new LocationSharingSession(UUID.randomUUID(), USER, GROUP, expiresAt.minus(Duration.ofHours(1)), expiresAt, true);
    }
}
