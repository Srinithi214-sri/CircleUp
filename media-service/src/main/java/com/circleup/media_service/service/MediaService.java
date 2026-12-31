package com.circleup.media_service.service;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartFile;

import com.circleup.media_service.dto.MediaResponse;
import com.circleup.media_service.exception.InvalidFileException;
import com.circleup.media_service.exception.InvalidRequestException;
import com.circleup.media_service.exception.MediaNotFoundException;
import com.circleup.media_service.exception.NotGroupMemberException;
import com.circleup.media_service.exception.OperationNotPermittedException;
import com.circleup.media_service.exception.StorageException;
import com.circleup.media_service.model.Media;
import com.circleup.media_service.repository.MediaFavoriteRepository;
import com.circleup.media_service.repository.MediaRepository;

import lombok.extern.slf4j.Slf4j;
import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

/**
 * Stores uploaded images: the bytes in SeaweedFS under images/&lt;UUID&gt;.&lt;ext&gt;, the metadata
 * in the media table.
 *
 * <p>Not transactional on purpose: the group-service call and the SeaweedFS upload must not hold a
 * database transaction open. The repository's save runs in its own short transaction.
 */
@Slf4j
@Service
public class MediaService {

    static final long MAX_FILE_SIZE = 10L * 1024 * 1024;

    private static final int MAX_FILE_NAME_LENGTH = 255;

    // Images accepted, recognised by their first bytes; the browser's Content-Type is not trusted
    enum ImageType {
        JPEG("image/jpeg", "jpg"),
        PNG("image/png", "png"),
        GIF("image/gif", "gif"),
        WEBP("image/webp", "webp");

        final String contentType;
        final String extension;

        ImageType(String contentType, String extension) {
            this.contentType = contentType;
            this.extension = extension;
        }
    }

    private static final byte[] JPEG_SIGNATURE = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
    private static final byte[] PNG_SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};
    private static final byte[] GIF87A_SIGNATURE = {'G', 'I', 'F', '8', '7', 'a'};
    private static final byte[] GIF89A_SIGNATURE = {'G', 'I', 'F', '8', '9', 'a'};
    private static final byte[] RIFF_SIGNATURE = {'R', 'I', 'F', 'F'};
    private static final byte[] WEBP_SIGNATURE = {'W', 'E', 'B', 'P'};

    private final S3Client s3Client;
    private final MediaRepository mediaRepository;
    private final MediaFavoriteRepository favoriteRepository;
    private final GroupMembershipClient groupMembershipClient;
    private final AlbumService albumService;
    private final ThumbnailService thumbnailService;
    private final String bucket;

    public MediaService(
            S3Client s3Client,
            MediaRepository mediaRepository,
            MediaFavoriteRepository favoriteRepository,
            GroupMembershipClient groupMembershipClient,
            AlbumService albumService,
            ThumbnailService thumbnailService,
            @Value("${seaweedfs.bucket}") String bucket) {
        this.s3Client = s3Client;
        this.mediaRepository = mediaRepository;
        this.favoriteRepository = favoriteRepository;
        this.groupMembershipClient = groupMembershipClient;
        this.albumService = albumService;
        this.thumbnailService = thumbnailService;
        this.bucket = bucket;
    }

    /**
     * Validates and stores an image.
     *
     * @param groupId     the group to upload to, or null for a personal upload
     * @param albumId     the album to put the image in, or null; requires groupId and must belong to it
     * @param bearerToken the caller's JWT, forwarded to group-service; only used for group uploads
     * @throws InvalidFileException                    empty, unreadable or not an allowed image
     * @throws InvalidRequestException                 albumId without groupId, or an album of another group
     * @throws com.circleup.media_service.exception.AlbumNotFoundException the album does not exist
     * @throws MaxUploadSizeExceededException          larger than 10 MB
     * @throws NotGroupMemberException                 the caller is not a member of the group
     * @throws com.circleup.media_service.exception.GroupServiceUnavailableException membership could not be checked
     * @throws StorageException                        SeaweedFS could not store the image
     */
    public MediaResponse upload(MultipartFile file, UUID groupId, UUID albumId, UUID uploaderId, String bearerToken) {
        if (albumId != null && groupId == null) {
            throw new InvalidRequestException("groupId is required when albumId is given");
        }
        if (file == null || file.isEmpty()) {
            throw new InvalidFileException("The file is empty");
        }
        if (file.getSize() > MAX_FILE_SIZE) {
            throw new MaxUploadSizeExceededException(MAX_FILE_SIZE);
        }
        ImageType type = detectType(file);

        // Personal uploads (no group) need no group-service call
        if (groupId != null && !groupMembershipClient.isMember(groupId, uploaderId, bearerToken)) {
            throw new NotGroupMemberException(groupId);
        }
        // Checked after membership, so non-members learn nothing about the group's albums
        if (albumId != null) {
            albumService.requireAlbumInGroup(albumId, groupId);
        }

        // The thumbnail shares the original's UUID: images/<UUID>.<ext> and thumbnails/<UUID>.jpg
        UUID storageId = UUID.randomUUID();
        String objectKey = "images/" + storageId + "." + type.extension;
        putObject(objectKey, file, type);

        // Optional: null when no thumbnail could be made or stored; the upload still succeeds
        String thumbnailKey = type == ImageType.WEBP ? null : storeThumbnail("thumbnails/" + storageId + ".jpg", file);

        Media media = new Media();
        media.setFileName(cleanFileName(file.getOriginalFilename(), type));
        media.setObjectKey(objectKey);
        media.setContentType(type.contentType);
        media.setFileSize(file.getSize());
        media.setUploadedBy(uploaderId);
        media.setGroupId(groupId);
        media.setAlbumId(albumId);
        media.setThumbnailKey(thumbnailKey);

        try {
            return MediaResponse.from(mediaRepository.save(media));
        } catch (RuntimeException e) {
            // The images are stored but have no metadata row: remove the objects this request created
            deleteObjectQuietly(objectKey);
            if (thumbnailKey != null) {
                deleteObjectQuietly(thumbnailKey);
            }
            throw e;
        }
    }


    /**
     * Returns all photos belonging to an album.
     * Only current members of the album's group can view them.
     */
    public List<MediaResponse> getAlbumPhotos(
            UUID albumId,
            UUID userId,
            String bearerToken) {

        // Verify album exists and caller is a group member
        albumService.getAlbum(albumId, userId, bearerToken);

        // Retrieve all photos belonging to this album
        return withFavorites(mediaRepository.findAllByAlbumIdOrderByCreatedAtDesc(albumId), userId);
    }

    /**
     * The caller's own images in a group, newest first. Only current members of the group.
     *
     * @throws NotGroupMemberException                 the caller is not a member of the group
     * @throws com.circleup.media_service.exception.GroupServiceUnavailableException membership could not be checked
     */
    public List<MediaResponse> getMyGroupPhotos(UUID groupId, UUID userId, String bearerToken) {
        requireMember(groupId, userId, bearerToken);

        return withFavorites(mediaRepository.findAllByGroupIdAndUploadedByOrderByCreatedAtDesc(groupId, userId), userId);
    }

    /**
     * Favorites the image for the caller; doing it again changes nothing. Only an image the caller
     * can view: personal images by their uploader, group images by current members of the group.
     *
     * @throws MediaNotFoundException                 no such image
     * @throws OperationNotPermittedException         someone else's personal image
     * @throws NotGroupMemberException                not a member of the image's group
     * @throws com.circleup.media_service.exception.GroupServiceUnavailableException membership could not be checked
     */
    public void addFavorite(UUID mediaId, UUID userId, String bearerToken) {
        Media media = findMedia(mediaId);
        requireCanView(media, userId, bearerToken);
        try {
            favoriteRepository.addFavorite(userId, mediaId);
        } catch (DataIntegrityViolationException e) {
            // The image was deleted between the check and the insert (foreign key)
            throw new MediaNotFoundException(mediaId);
        }
    }

    /**
     * Removes the caller's own favorite. Doing it again, or for an image that is gone or no longer
     * accessible, changes nothing and reveals nothing, so no access check is needed.
     */
    public void removeFavorite(UUID mediaId, UUID userId) {
        favoriteRepository.removeFavorite(userId, mediaId);
    }

    /**
     * The caller's favorites, most recently favorited first, without the images they can no longer
     * view (someone else's personal image, or a group they're no longer in). Those favorites are
     * kept, not deleted, so they come back if access does. Group-service is asked once per group.
     *
     * @throws com.circleup.media_service.exception.GroupServiceUnavailableException membership could not be checked
     */
    public List<MediaResponse> getFavorites(UUID userId, String bearerToken) {
        Map<UUID, Boolean> membership = new HashMap<>();
        return favoriteRepository.findFavoriteMedia(userId).stream()
                .filter(media -> media.getGroupId() == null
                        ? media.getUploadedBy().equals(userId)
                        : membership.computeIfAbsent(media.getGroupId(),
                                groupId -> groupMembershipClient.isMember(groupId, userId, bearerToken)))
                .map(media -> MediaResponse.from(media, true))
                .toList();
    }

    // Responses for a list, with the caller's favorites looked up in one query
    private List<MediaResponse> withFavorites(List<Media> mediaList, UUID userId) {
        if (mediaList.isEmpty()) {
            return List.of();
        }
        Set<UUID> favorites = favoriteRepository.findFavoriteMediaIds(
                userId, mediaList.stream().map(Media::getId).toList());
        return mediaList.stream()
                .map(media -> MediaResponse.from(media, favorites.contains(media.getId())))
                .toList();
    }

    // Also used by UpiQrService, so QR images are checked the same way
    static ImageType detectType(MultipartFile file) {
        byte[] header;
        try (InputStream in = file.getInputStream()) {
            header = in.readNBytes(12);
        } catch (IOException e) {
            throw new InvalidFileException("The file could not be read");
        }

        if (startsWith(header, JPEG_SIGNATURE)) {
            return ImageType.JPEG;
        }
        if (startsWith(header, PNG_SIGNATURE)) {
            return ImageType.PNG;
        }
        if (startsWith(header, GIF87A_SIGNATURE) || startsWith(header, GIF89A_SIGNATURE)) {
            return ImageType.GIF;
        }
        // WebP: "RIFF", 4 bytes of size, then "WEBP"
        if (startsWith(header, RIFF_SIGNATURE) && header.length >= 12
                && Arrays.equals(header, 8, 12, WEBP_SIGNATURE, 0, 4)) {
            return ImageType.WEBP;
        }
        throw new InvalidFileException("Only JPEG, PNG, WebP and GIF images are allowed");
    }

    private static boolean startsWith(byte[] data, byte[] prefix) {
        return data.length >= prefix.length && Arrays.equals(data, 0, prefix.length, prefix, 0, prefix.length);
    }

    private void putObject(String objectKey, MultipartFile file, ImageType type) {
        PutObjectRequest request = PutObjectRequest.builder()
                .bucket(bucket)
                .key(objectKey)
                .contentType(type.contentType)
                .contentLength(file.getSize())
                .build();
        try (InputStream in = file.getInputStream()) {
            s3Client.putObject(request, RequestBody.fromInputStream(in, file.getSize()));
        } catch (IOException e) {
            throw new InvalidFileException("The file could not be read");
        } catch (SdkException e) {
            throw new StorageException("Upload of " + objectKey + " failed", e);
        }
    }

    // Returns the key, or null if no thumbnail could be made or SeaweedFS refused it
    private String storeThumbnail(String thumbnailKey, MultipartFile file) {
        Optional<byte[]> thumbnail = thumbnailService.create(file);
        if (thumbnail.isEmpty()) {
            return null;
        }
        PutObjectRequest request = PutObjectRequest.builder()
                .bucket(bucket)
                .key(thumbnailKey)
                .contentType("image/jpeg")
                .build();
        try {
            s3Client.putObject(request, RequestBody.fromBytes(thumbnail.get()));
            return thumbnailKey;
        } catch (SdkException e) {
            log.warn("Thumbnail upload of {} failed; continuing without a thumbnail: {}", thumbnailKey, e.toString());
            return null;
        }
    }

    /**
     * A stored file, ready to stream to the client. Whoever writes it out must close {@code content}.
     *
     * @param fileName the original file name; null for thumbnails
     */
    public record StoredFile(InputStream content, String contentType, long contentLength, String fileName) {
    }

    /**
     * Metadata for one image without streaming its bytes. Uses the same access rules as
     * {@link #download}: personal images are uploader-only; group images require membership.
     */
    public MediaResponse getMetadata(UUID mediaId, UUID userId, String bearerToken) {
        Media media = findMedia(mediaId);
        requireCanView(media, userId, bearerToken);
        return MediaResponse.from(media);
    }

    /**
     * The original image. Personal images: only the uploader. Group images: any current member.
     *
     * @throws MediaNotFoundException                 no such image
     * @throws OperationNotPermittedException         someone else's personal image
     * @throws NotGroupMemberException                not a member of the image's group
     * @throws StorageException                       SeaweedFS could not return the file
     */
    public StoredFile download(UUID mediaId, UUID userId, String bearerToken) {
        Media media = findMedia(mediaId);
        requireCanView(media, userId, bearerToken);

        ResponseInputStream<GetObjectResponse> content = getObject(media.getObjectKey());
        return new StoredFile(content, media.getContentType(), content.response().contentLength(), media.getFileName());
    }

    /**
     * The JPEG thumbnail, with the same access rules as {@link #download}.
     *
     * @throws MediaNotFoundException also when the image has no thumbnail
     */
    public StoredFile thumbnail(UUID mediaId, UUID userId, String bearerToken) {
        Media media = findMedia(mediaId);
        requireCanView(media, userId, bearerToken);

        if (media.getThumbnailKey() == null) {
            throw new MediaNotFoundException("This image has no thumbnail");
        }
        ResponseInputStream<GetObjectResponse> content = getObject(media.getThumbnailKey());
        return new StoredFile(content, "image/jpeg", content.response().contentLength(), null);
    }

    /**
     * Only the uploader may delete an image, and for a group image only while still a member.
     * The metadata row goes first; the original and thumbnail are then removed from SeaweedFS on a
     * best-effort basis (a failure is logged and leaves an unreferenced object, never a broken row).
     * Albums and other images are not affected.
     */
    public void delete(UUID mediaId, UUID userId, String bearerToken) {
        Media media = findMedia(mediaId);
        if (!media.getUploadedBy().equals(userId)) {
            throw new OperationNotPermittedException("Only the uploader can delete this image");
        }
        if (media.getGroupId() != null) {
            requireMember(media.getGroupId(), userId, bearerToken);
        }

        mediaRepository.delete(media);

        deleteObjectQuietly(media.getObjectKey());
        if (media.getThumbnailKey() != null) {
            deleteObjectQuietly(media.getThumbnailKey());
        }
    }

    private Media findMedia(UUID mediaId) {
        return mediaRepository.findById(mediaId).orElseThrow(() -> new MediaNotFoundException(mediaId));
    }

    private void requireCanView(Media media, UUID userId, String bearerToken) {
        if (media.getGroupId() == null) {
            if (!media.getUploadedBy().equals(userId)) {
                throw new OperationNotPermittedException("You cannot access this image");
            }
        } else {
            requireMember(media.getGroupId(), userId, bearerToken);
        }
    }

    private void requireMember(UUID groupId, UUID userId, String bearerToken) {
        if (!groupMembershipClient.isMember(groupId, userId, bearerToken)) {
            throw new NotGroupMemberException(groupId);
        }
    }

    // Opened before the response starts, so a SeaweedFS failure (including a missing object) can
    // still become a 502 instead of a broken download
    private ResponseInputStream<GetObjectResponse> getObject(String objectKey) {
        try {
            return s3Client.getObject(GetObjectRequest.builder().bucket(bucket).key(objectKey).build());
        } catch (SdkException e) {
            throw new StorageException("Download of " + objectKey + " failed", e);
        }
    }

    // Best effort: a failure is logged, not thrown, so the client still sees the original
    // outcome (the upload error, or the completed delete)
    private void deleteObjectQuietly(String objectKey) {
        try {
            s3Client.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(objectKey).build());
        } catch (SdkException e) {
            log.error("Could not remove object {}; it is left unreferenced in the bucket", objectKey, e);
        }
    }

    // Keeps only the name part of what the browser sent (no folders), without control characters,
    // and at most 255 characters to fit the file_name column
    private static String cleanFileName(String originalFileName, ImageType type) {
        String name = originalFileName == null ? "" : originalFileName.replace('\\', '/');
        name = StringUtils.getFilename(name);
        name = name == null ? "" : name.replaceAll("\\p{Cntrl}", "").strip();
        if (name.isEmpty()) {
            name = "image." + type.extension;
        }
        return name.length() > MAX_FILE_NAME_LENGTH ? name.substring(0, MAX_FILE_NAME_LENGTH) : name;
    }
}
