package com.circleup.media_service.service;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartFile;

import com.circleup.media_service.dto.MediaResponse;
import com.circleup.media_service.exception.InvalidFileException;
import com.circleup.media_service.exception.InvalidRequestException;
import com.circleup.media_service.exception.NotGroupMemberException;
import com.circleup.media_service.exception.StorageException;
import com.circleup.media_service.model.Media;
import com.circleup.media_service.repository.MediaRepository;

import lombok.extern.slf4j.Slf4j;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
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
    private final GroupMembershipClient groupMembershipClient;
    private final AlbumService albumService;
    private final ThumbnailService thumbnailService;
    private final String bucket;

    public MediaService(
            S3Client s3Client,
            MediaRepository mediaRepository,
            GroupMembershipClient groupMembershipClient,
            AlbumService albumService,
            ThumbnailService thumbnailService,
            @Value("${seaweedfs.bucket}") String bucket) {
        this.s3Client = s3Client;
        this.mediaRepository = mediaRepository;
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

    private ImageType detectType(MultipartFile file) {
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

    // Internal cleanup only (there is no delete API). A failure here is logged, not thrown,
    // so the client still sees the original error.
    private void deleteObjectQuietly(String objectKey) {
        try {
            s3Client.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(objectKey).build());
        } catch (SdkException e) {
            log.error("Could not remove orphaned object {} after a failed metadata save", objectKey, e);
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
