package com.circleup.media_service.service;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.circleup.media_service.dto.AlbumResponse;
import com.circleup.media_service.dto.CreateAlbumRequest;
import com.circleup.media_service.exception.AlbumNotFoundException;
import com.circleup.media_service.exception.InvalidRequestException;
import com.circleup.media_service.exception.NotGroupMemberException;
import com.circleup.media_service.exception.OperationNotPermittedException;
import com.circleup.media_service.model.Album;
import com.circleup.media_service.repository.AlbumRepository;

/**
 * Shared albums of a group. Every operation first checks with group-service (gRPC IsMember) that the
 * caller is a member of the album's group; if group-service cannot answer, the operation is refused
 * (GroupServiceUnavailableException, 503).
 *
 * <p>Not transactional on purpose: the group-service call must not hold a database transaction open.
 * Each repository call runs in its own short transaction.
 */
@Service
public class AlbumService {

    private final AlbumRepository albumRepository;
    private final GroupMembershipClient groupMembershipClient;

    public AlbumService(AlbumRepository albumRepository, GroupMembershipClient groupMembershipClient) {
        this.albumRepository = albumRepository;
        this.groupMembershipClient = groupMembershipClient;
    }

    /** Any member of the group may create an album in it. */
    public AlbumResponse create(CreateAlbumRequest request, UUID userId, String bearerToken) {
        requireMember(request.groupId(), userId, bearerToken);

        Album album = new Album();
        album.setName(request.name().strip());
        album.setGroupId(request.groupId());
        album.setCreatedBy(userId);
        return AlbumResponse.from(albumRepository.save(album));
    }

    /** Albums of a group, newest first. Members only. */
    public List<AlbumResponse> getGroupAlbums(UUID groupId, UUID userId, String bearerToken) {
        requireMember(groupId, userId, bearerToken);

        return albumRepository.findByGroupIdOrderByCreatedAtDescIdAsc(groupId).stream()
                .map(AlbumResponse::from)
                .toList();
    }

    /** One album. Members of its group only. */
    public AlbumResponse getAlbum(UUID albumId, UUID userId, String bearerToken) {
        Album album = findAlbum(albumId);
        requireMember(album.getGroupId(), userId, bearerToken);
        return AlbumResponse.from(album);
    }

    /**
     * Only the album's creator may delete it, and only while still a member of its group.
     * The album's images are kept: the database sets their album_id to NULL (Flyway V4).
     */
    public void delete(UUID albumId, UUID userId, String bearerToken) {
        Album album = findAlbum(albumId);
        requireMember(album.getGroupId(), userId, bearerToken);

        if (!album.getCreatedBy().equals(userId)) {
            throw new OperationNotPermittedException("Only the album's creator can delete it");
        }
        albumRepository.delete(album);
    }

    /**
     * For uploads into an album: the album must exist and belong to the given group.
     * The caller's membership of that group must already have been checked.
     */
    void requireAlbumInGroup(UUID albumId, UUID groupId) {
        Album album = findAlbum(albumId);
        if (!album.getGroupId().equals(groupId)) {
            throw new InvalidRequestException("The album does not belong to group " + groupId);
        }
    }

    private Album findAlbum(UUID albumId) {
        return albumRepository.findById(albumId).orElseThrow(() -> new AlbumNotFoundException(albumId));
    }

    private void requireMember(UUID groupId, UUID userId, String bearerToken) {
        if (!groupMembershipClient.isMember(groupId, userId, bearerToken)) {
            throw new NotGroupMemberException(groupId);
        }
    }
}
