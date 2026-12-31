package com.circleup.media_service.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.orm.ObjectOptimisticLockingFailureException;

import com.circleup.media_service.dto.UpiQrResponse;
import com.circleup.media_service.exception.GroupNotFoundException;
import com.circleup.media_service.exception.GroupServiceUnavailableException;
import com.circleup.media_service.exception.InvalidFileException;
import com.circleup.media_service.exception.InvalidRequestException;
import com.circleup.media_service.exception.NotGroupMemberException;
import com.circleup.media_service.exception.OperationNotPermittedException;
import com.circleup.media_service.exception.StorageException;
import com.circleup.media_service.exception.UpiQrConflictException;
import com.circleup.media_service.exception.UpiQrNotFoundException;
import com.circleup.media_service.model.UpiQrCode;
import com.circleup.media_service.repository.UpiQrCodeRepository;

import software.amazon.awssdk.core.ResponseInputStream;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.AbortableInputStream;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

@ExtendWith(MockitoExtension.class)
class UpiQrServiceTest {

    private static final String BUCKET = "circleup-images";
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0, 0, 0, 13, 'I', 'H', 'D', 'R'};

    @Mock private S3Client s3Client;
    @Mock private UpiQrCodeRepository repository;
    @Mock private GroupMembershipClient groupMembershipClient;

    private UpiQrService service;

    private final UUID owner = UUID.randomUUID();
    private final UUID viewer = UUID.randomUUID();
    private final UUID group = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        service = new UpiQrService(s3Client, repository, groupMembershipClient, BUCKET);
    }

    private static MockMultipartFile png() {
        return new MockMultipartFile("file", "qr.png", "image/png", PNG);
    }

    private UpiQrCode storedQr(String objectKey) {
        UpiQrCode qr = new UpiQrCode();
        qr.setOwnerId(owner);
        qr.setObjectKey(objectKey);
        qr.setContentType("image/png");
        qr.setFileSize(PNG.length);
        qr.setVersion(0L);
        qr.setCreatedAt(Instant.parse("2026-12-30T10:00:00Z"));
        qr.setUpdatedAt(Instant.parse("2026-12-30T10:00:00Z"));
        return qr;
    }

    // ---------- Upload and replace ----------

    @Test
    void firstUploadStoresTheImageUnderUpiQrAndSavesItForTheOwner() {
        when(repository.findById(owner)).thenReturn(Optional.empty());
        when(repository.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));

        UpiQrService.SavedQr saved = service.upload(png(), owner);

        ArgumentCaptor<PutObjectRequest> put = ArgumentCaptor.forClass(PutObjectRequest.class);
        verify(s3Client).putObject(put.capture(), any(RequestBody.class));
        assertThat(put.getValue().bucket()).isEqualTo(BUCKET);
        assertThat(put.getValue().key()).startsWith("upi-qr/").endsWith(".png");
        assertThat(put.getValue().contentType()).isEqualTo("image/png");

        ArgumentCaptor<UpiQrCode> row = ArgumentCaptor.forClass(UpiQrCode.class);
        verify(repository).saveAndFlush(row.capture());
        assertThat(row.getValue().getOwnerId()).isEqualTo(owner);
        assertThat(row.getValue().getObjectKey()).isEqualTo(put.getValue().key());
        assertThat(row.getValue().getFileSize()).isEqualTo(PNG.length);

        assertThat(saved.created()).isTrue();
        assertThat(saved.qr().ownerId()).isEqualTo(owner);
        assertThat(saved.qr().contentType()).isEqualTo("image/png");
        verify(s3Client, never()).deleteObject(any(DeleteObjectRequest.class));
    }

    @Test
    void replacingStoresTheNewImageThenRemovesTheOldOneAfterSaving() {
        when(repository.findById(owner)).thenReturn(Optional.of(storedQr("upi-qr/old.png")));
        when(repository.saveAndFlush(any())).thenAnswer(call -> call.getArgument(0));

        UpiQrService.SavedQr saved = service.upload(png(), owner);

        assertThat(saved.created()).isFalse();
        ArgumentCaptor<UpiQrCode> row = ArgumentCaptor.forClass(UpiQrCode.class);
        verify(repository).saveAndFlush(row.capture());
        assertThat(row.getValue().getObjectKey()).startsWith("upi-qr/").isNotEqualTo("upi-qr/old.png");

        ArgumentCaptor<DeleteObjectRequest> deleted = ArgumentCaptor.forClass(DeleteObjectRequest.class);
        verify(s3Client).deleteObject(deleted.capture());
        assertThat(deleted.getValue().key()).isEqualTo("upi-qr/old.png");
    }

    @Test
    void aFileThatIsNotAnImageIsRejectedBeforeAnythingIsStored() {
        MockMultipartFile text = new MockMultipartFile("file", "qr.png", "image/png", "not an image".getBytes());

        assertThatThrownBy(() -> service.upload(text, owner)).isInstanceOf(InvalidFileException.class);
        verifyNoInteractions(s3Client, repository);
    }

    @Test
    void anEmptyFileIsRejected() {
        MockMultipartFile empty = new MockMultipartFile("file", "qr.png", "image/png", new byte[0]);

        assertThatThrownBy(() -> service.upload(empty, owner)).isInstanceOf(InvalidFileException.class);
        verifyNoInteractions(s3Client, repository);
    }

    @Test
    void aStorageFailureSavesNothing() {
        when(repository.findById(owner)).thenReturn(Optional.empty());
        when(s3Client.putObject(any(PutObjectRequest.class), any(RequestBody.class)))
                .thenThrow(SdkClientException.create("SeaweedFS is down"));

        assertThatThrownBy(() -> service.upload(png(), owner)).isInstanceOf(StorageException.class);
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void losingARaceToASimultaneousFirstUploadRemovesOnlyTheNewImage() {
        when(repository.findById(owner)).thenReturn(Optional.empty());
        when(repository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("duplicate key"));

        assertThatThrownBy(() -> service.upload(png(), owner)).isInstanceOf(UpiQrConflictException.class);

        ArgumentCaptor<PutObjectRequest> put = ArgumentCaptor.forClass(PutObjectRequest.class);
        verify(s3Client).putObject(put.capture(), any(RequestBody.class));
        ArgumentCaptor<DeleteObjectRequest> deleted = ArgumentCaptor.forClass(DeleteObjectRequest.class);
        verify(s3Client).deleteObject(deleted.capture());
        assertThat(deleted.getValue().key()).isEqualTo(put.getValue().key());
    }

    @Test
    void losingARaceToASimultaneousReplacementKeepsTheImageThatWon() {
        when(repository.findById(owner)).thenReturn(Optional.of(storedQr("upi-qr/old.png")));
        when(repository.saveAndFlush(any()))
                .thenThrow(new ObjectOptimisticLockingFailureException(UpiQrCode.class, owner));

        assertThatThrownBy(() -> service.upload(png(), owner)).isInstanceOf(UpiQrConflictException.class);

        ArgumentCaptor<DeleteObjectRequest> deleted = ArgumentCaptor.forClass(DeleteObjectRequest.class);
        verify(s3Client).deleteObject(deleted.capture());
        assertThat(deleted.getValue().key()).isNotEqualTo("upi-qr/old.png");
    }

    // ---------- Viewing ----------

    @Test
    void theOwnerSeesTheirOwnQrWithoutAGroupOrAGroupServiceCall() {
        when(repository.findById(owner)).thenReturn(Optional.of(storedQr("upi-qr/a.png")));

        UpiQrResponse qr = service.getForViewer(owner, null, owner, "tok-owner");

        assertThat(qr.ownerId()).isEqualTo(owner);
        verifyNoInteractions(groupMembershipClient);
    }

    @Test
    void someoneInTheSameGroupCanSeeTheQr() {
        when(groupMembershipClient.getMembers(group, "tok-viewer")).thenReturn(List.of(owner, viewer));
        when(repository.findById(owner)).thenReturn(Optional.of(storedQr("upi-qr/a.png")));

        assertThat(service.getForViewer(owner, group, viewer, "tok-viewer").ownerId()).isEqualTo(owner);
    }

    @Test
    void aViewerWhoIsNotInTheGroupIsRefusedBeforeTheQrIsLookedUp() {
        when(groupMembershipClient.getMembers(group, "tok-viewer")).thenReturn(List.of(owner));

        assertThatThrownBy(() -> service.getForViewer(owner, group, viewer, "tok-viewer"))
                .isInstanceOf(NotGroupMemberException.class);
        verifyNoInteractions(repository);
    }

    @Test
    void anOwnerWhoIsNotInTheGroupCannotBeLookedUpThroughIt() {
        when(groupMembershipClient.getMembers(group, "tok-viewer")).thenReturn(List.of(viewer));

        assertThatThrownBy(() -> service.getImageForViewer(owner, group, viewer, "tok-viewer"))
                .isInstanceOf(OperationNotPermittedException.class);
        verifyNoInteractions(repository, s3Client);
    }

    @Test
    void anotherUsersQrNeedsAGroup() {
        assertThatThrownBy(() -> service.getForViewer(owner, null, viewer, "tok-viewer"))
                .isInstanceOf(InvalidRequestException.class);
        verifyNoInteractions(groupMembershipClient, repository);
    }

    @Test
    void aGroupThatDoesNotExistIsAnsweredLikeOneTheViewerIsNotIn() {
        when(groupMembershipClient.getMembers(group, "tok-viewer")).thenThrow(new GroupNotFoundException(group));

        assertThatThrownBy(() -> service.getForViewer(owner, group, viewer, "tok-viewer"))
                .isInstanceOf(NotGroupMemberException.class);
        verifyNoInteractions(repository);
    }

    @Test
    void groupServiceBeingUnavailableIsPassedOn() {
        when(groupMembershipClient.getMembers(group, "tok-viewer"))
                .thenThrow(new GroupServiceUnavailableException("GetMembers", new RuntimeException("down")));

        assertThatThrownBy(() -> service.getForViewer(owner, group, viewer, "tok-viewer"))
                .isInstanceOf(GroupServiceUnavailableException.class);
        verifyNoInteractions(repository);
    }

    @Test
    void aSharedGroupMemberWithoutAQrIsNotFound() {
        when(groupMembershipClient.getMembers(group, "tok-viewer")).thenReturn(List.of(owner, viewer));
        when(repository.findById(owner)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getForViewer(owner, group, viewer, "tok-viewer"))
                .isInstanceOf(UpiQrNotFoundException.class);
    }

    @Test
    void theImageIsStreamedFromTheStoredObject() throws Exception {
        when(groupMembershipClient.getMembers(group, "tok-viewer")).thenReturn(List.of(owner, viewer));
        when(repository.findById(owner)).thenReturn(Optional.of(storedQr("upi-qr/a.png")));
        when(s3Client.getObject(any(GetObjectRequest.class))).thenReturn(new ResponseInputStream<>(
                GetObjectResponse.builder().contentLength((long) PNG.length).build(),
                AbortableInputStream.create(new ByteArrayInputStream(PNG))));

        MediaService.StoredFile file = service.getImageForViewer(owner, group, viewer, "tok-viewer");

        ArgumentCaptor<GetObjectRequest> get = ArgumentCaptor.forClass(GetObjectRequest.class);
        verify(s3Client).getObject(get.capture());
        assertThat(get.getValue().key()).isEqualTo("upi-qr/a.png");
        assertThat(file.contentType()).isEqualTo("image/png");
        assertThat(file.contentLength()).isEqualTo(PNG.length);
        assertThat(Arrays.equals(file.content().readAllBytes(), PNG)).isTrue();
    }

    @Test
    void aStorageFailureWhenReadingIsReported() {
        when(repository.findById(owner)).thenReturn(Optional.of(storedQr("upi-qr/a.png")));
        when(s3Client.getObject(any(GetObjectRequest.class))).thenThrow(SdkClientException.create("down"));

        assertThatThrownBy(() -> service.getOwnImage(owner)).isInstanceOf(StorageException.class);
    }

    @Test
    void theOwnersOwnQrIsNotFoundWhenThereIsNone() {
        when(repository.findById(owner)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getOwn(owner)).isInstanceOf(UpiQrNotFoundException.class);
    }

    // ---------- Delete ----------

    @Test
    void deletingRemovesTheRowThenTheImage() {
        UpiQrCode qr = storedQr("upi-qr/a.png");
        when(repository.findById(owner)).thenReturn(Optional.of(qr));

        service.delete(owner);

        verify(repository).delete(qr);
        ArgumentCaptor<DeleteObjectRequest> deleted = ArgumentCaptor.forClass(DeleteObjectRequest.class);
        verify(s3Client).deleteObject(deleted.capture());
        assertThat(deleted.getValue().key()).isEqualTo("upi-qr/a.png");
    }

    @Test
    void deletingWhenThereIsNoQrIsNotFound() {
        when(repository.findById(owner)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.delete(owner)).isInstanceOf(UpiQrNotFoundException.class);
        verifyNoInteractions(s3Client);
    }
}
