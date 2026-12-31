package com.circleup.media_service.service;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartFile;

import com.circleup.media_service.dto.UpiQrResponse;
import com.circleup.media_service.exception.GroupNotFoundException;
import com.circleup.media_service.exception.InvalidFileException;
import com.circleup.media_service.exception.InvalidRequestException;
import com.circleup.media_service.exception.NotGroupMemberException;
import com.circleup.media_service.exception.OperationNotPermittedException;
import com.circleup.media_service.exception.StorageException;
import com.circleup.media_service.exception.UpiQrConflictException;
import com.circleup.media_service.exception.UpiQrNotFoundException;
import com.circleup.media_service.model.UpiQrCode;
import com.circleup.media_service.repository.UpiQrCodeRepository;
import com.circleup.media_service.service.MediaService.ImageType;
import com.circleup.media_service.service.MediaService.StoredFile;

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
 * Each user's own UPI QR image: the bytes in SeaweedFS under upi-qr/&lt;UUID&gt;.&lt;ext&gt;, the
 * metadata in upi_qr_codes, one row per user. Kept apart from photos (no Media row), so QR codes
 * never appear in photo lists, albums, favorites or the photo endpoints.
 *
 * <ul>
 * <li>Upload, replace, delete: only the owner, who is always the caller.</li>
 * <li>View: the owner, or someone who shares a group with the owner. Group-service cannot list a
 * user's groups, so the viewer names the group they share and both must be members of it.</li>
 * </ul>
 *
 * <p>Not transactional on purpose, like MediaService: the group-service call and the SeaweedFS
 * upload must not hold a database transaction open.
 */
@Slf4j
@Service
public class UpiQrService {

    private static final String OBJECT_PREFIX = "upi-qr/";

    private final S3Client s3Client;
    private final UpiQrCodeRepository repository;
    private final GroupMembershipClient groupMembershipClient;
    private final String bucket;

    public UpiQrService(
            S3Client s3Client,
            UpiQrCodeRepository repository,
            GroupMembershipClient groupMembershipClient,
            @Value("${seaweedfs.bucket}") String bucket) {
        this.s3Client = s3Client;
        this.repository = repository;
        this.groupMembershipClient = groupMembershipClient;
        this.bucket = bucket;
    }

    /**
     * The result of an upload.
     *
     * @param created true for the owner's first QR, false when it replaced an earlier one
     */
    public record SavedQr(UpiQrResponse qr, boolean created) {
    }

    /**
     * Stores the caller's QR image, replacing any earlier one. The new image is stored first; the
     * earlier image is only removed once the new one is saved, so a failure never leaves the owner
     * without a QR.
     *
     * @throws InvalidFileException           empty, unreadable or not an allowed image
     * @throws MaxUploadSizeExceededException larger than 10 MB
     * @throws StorageException               SeaweedFS could not store the image
     * @throws UpiQrConflictException         another upload or delete of this QR happened at the same moment
     */
    public SavedQr upload(MultipartFile file, UUID ownerId) {
        if (file == null || file.isEmpty()) {
            throw new InvalidFileException("The file is empty");
        }
        if (file.getSize() > MediaService.MAX_FILE_SIZE) {
            throw new MaxUploadSizeExceededException(MediaService.MAX_FILE_SIZE);
        }
        ImageType type = MediaService.detectType(file);

        Optional<UpiQrCode> existing = repository.findById(ownerId);
        String objectKey = OBJECT_PREFIX + UUID.randomUUID() + "." + type.extension;
        putObject(objectKey, file, type);

        UpiQrCode qr = existing.orElseGet(() -> {
            UpiQrCode created = new UpiQrCode();
            created.setOwnerId(ownerId);
            return created;
        });
        String previousKey = existing.map(UpiQrCode::getObjectKey).orElse(null);
        qr.setObjectKey(objectKey);
        qr.setContentType(type.contentType);
        qr.setFileSize(file.getSize());

        UpiQrCode saved;
        try {
            saved = repository.saveAndFlush(qr);
        } catch (DataIntegrityViolationException | OptimisticLockingFailureException e) {
            // Two first uploads (same key) or two replacements (same version) at once: this one lost
            deleteObjectQuietly(objectKey);
            throw new UpiQrConflictException();
        } catch (RuntimeException e) {
            deleteObjectQuietly(objectKey);
            throw e;
        }

        if (previousKey != null) {
            deleteObjectQuietly(previousKey);
        }
        return new SavedQr(UpiQrResponse.from(saved), existing.isEmpty());
    }

    /**
     * The caller's own QR metadata.
     *
     * @throws UpiQrNotFoundException the caller has no QR
     */
    public UpiQrResponse getOwn(UUID ownerId) {
        return UpiQrResponse.from(findQr(ownerId));
    }

    /**
     * The caller's own QR image.
     *
     * @throws UpiQrNotFoundException the caller has no QR
     * @throws StorageException       SeaweedFS could not return the file
     */
    public StoredFile getOwnImage(UUID ownerId) {
        return open(findQr(ownerId));
    }

    /**
     * Another user's QR metadata, for someone who shares the given group with them. Access is
     * checked before anything about the QR is looked up, so an outsider cannot tell whether it exists.
     *
     * @param groupId a group the viewer shares with the owner; not needed when viewing your own QR
     * @throws InvalidRequestException                 groupId is missing for another user's QR
     * @throws NotGroupMemberException                 the viewer is not a member of the group
     * @throws OperationNotPermittedException          the owner is not a member of the group
     * @throws com.circleup.media_service.exception.GroupServiceUnavailableException membership could not be checked
     * @throws UpiQrNotFoundException                  the owner has no QR
     */
    public UpiQrResponse getForViewer(UUID ownerId, UUID groupId, UUID viewerId, String bearerToken) {
        requireCanView(ownerId, groupId, viewerId, bearerToken);
        return UpiQrResponse.from(findQr(ownerId));
    }

    /**
     * Another user's QR image, with the same access rules as {@link #getForViewer}.
     *
     * @throws StorageException SeaweedFS could not return the file
     */
    public StoredFile getImageForViewer(UUID ownerId, UUID groupId, UUID viewerId, String bearerToken) {
        requireCanView(ownerId, groupId, viewerId, bearerToken);
        return open(findQr(ownerId));
    }

    /**
     * Deletes the caller's own QR. The row goes first; the image is then removed from SeaweedFS on a
     * best-effort basis, like photo deletion.
     *
     * @throws UpiQrNotFoundException the caller has no QR
     * @throws UpiQrConflictException the QR was replaced at the same moment
     */
    public void delete(UUID ownerId) {
        UpiQrCode qr = findQr(ownerId);
        try {
            // Its own transaction; a replacement saved since findQr fails the version check
            repository.delete(qr);
        } catch (OptimisticLockingFailureException e) {
            throw new UpiQrConflictException();
        }
        deleteObjectQuietly(qr.getObjectKey());
    }

    private UpiQrCode findQr(UUID ownerId) {
        return repository.findById(ownerId).orElseThrow(UpiQrNotFoundException::new);
    }

    // The owner always; anyone else only through a group both of them are in
    private void requireCanView(UUID ownerId, UUID groupId, UUID viewerId, String bearerToken) {
        if (ownerId.equals(viewerId)) {
            return;
        }
        if (groupId == null) {
            throw new InvalidRequestException("groupId is required to view another member's UPI QR");
        }
        List<UUID> members;
        try {
            members = groupMembershipClient.getMembers(groupId, bearerToken);
        } catch (GroupNotFoundException e) {
            // A group that does not exist is answered like one the viewer is not in
            throw new NotGroupMemberException(groupId);
        }
        if (!members.contains(viewerId)) {
            throw new NotGroupMemberException(groupId);
        }
        if (!members.contains(ownerId)) {
            throw new OperationNotPermittedException("You can only view the UPI QR of a member of this group");
        }
    }

    // Opened before the response starts, so a SeaweedFS failure can still become a 502
    private StoredFile open(UpiQrCode qr) {
        ResponseInputStream<GetObjectResponse> content;
        try {
            content = s3Client.getObject(GetObjectRequest.builder().bucket(bucket).key(qr.getObjectKey()).build());
        } catch (SdkException e) {
            throw new StorageException("Download of " + qr.getObjectKey() + " failed", e);
        }
        return new StoredFile(content, qr.getContentType(), content.response().contentLength(), null);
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

    // Best effort: a failure is logged, not thrown, so the client still sees the original outcome
    private void deleteObjectQuietly(String objectKey) {
        try {
            s3Client.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(objectKey).build());
        } catch (SdkException e) {
            log.error("Could not remove object {}; it is left unreferenced in the bucket", objectKey, e);
        }
    }
}
