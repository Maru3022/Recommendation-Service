package com.example.recommendationservice.controller;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import com.example.recommendationservice.model.MediaUploadReceipt;
import com.example.recommendationservice.repository.MediaUploadReceiptRepository;
import com.example.recommendationservice.storage.ObjectStorageService;
import com.example.recommendationservice.storage.StoredObject;
import org.springframework.dao.DataAccessResourceFailureException;
import java.io.ByteArrayInputStream;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.core.io.Resource;

class MediaControllerTest {

    @TempDir
    Path storage;

    @Test
    void uploadRejectsActiveSvgContent() throws Exception {
        MediaController controller = new MediaController(storage.toString());
        MockMultipartFile file = new MockMultipartFile(
                "file", "payload.svg", "image/svg+xml",
                "<svg xmlns=\"http://www.w3.org/2000/svg\"><script>alert(1)</script></svg>".getBytes());

        assertThrows(IllegalArgumentException.class, () -> controller.upload(file, "user-1", "PRIVATE"));
    }

    @Test
    void uploadRejectsHtmlDisguisedAsImage() throws Exception {
        MediaController controller = new MediaController(storage.toString());
        MockMultipartFile file = new MockMultipartFile(
                "file", "photo.png", "image/png", "<script>alert(1)</script>".getBytes());

        assertThrows(IllegalArgumentException.class, () -> controller.upload(file, "user-1", "PRIVATE"));
    }

    @Test
    void ownerCanDeleteUploadedMedia() throws Exception {
        MediaController controller = new MediaController(storage.toString());
        MockMultipartFile file = new MockMultipartFile(
                "file", "photo.png", "image/png",
                new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 1});

        var uploaded = controller.upload(file, "owner-1", "PRIVATE");
        String name = uploaded.getBody().get("url").substring("/api/v1/media/".length());

        assertTrue(java.nio.file.Files.exists(storage.resolve(name)));
        assertEquals(HttpStatus.NO_CONTENT, controller.delete(name, "owner-1", "USER").getStatusCode());
        assertFalse(java.nio.file.Files.exists(storage.resolve(name)));
    }

    @Test
    void anotherUserCannotDeleteMedia() throws Exception {
        MediaController controller = new MediaController(storage.toString());
        MockMultipartFile file = new MockMultipartFile(
                "file", "photo.png", "image/png",
                new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 1});

        String name = controller.upload(file, "owner-1", "PRIVATE").getBody().get("url")
                .substring("/api/v1/media/".length());

        assertEquals(HttpStatus.FORBIDDEN, controller.delete(name, "other-user", "USER").getStatusCode());
        assertTrue(java.nio.file.Files.exists(storage.resolve(name)));
    }

    @Test
    void adminCanDeleteMediaOwnedByAnotherUser() throws Exception {
        MediaController controller = new MediaController(storage.toString());
        MockMultipartFile file = new MockMultipartFile(
                "file", "photo.png", "image/png",
                new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 1});

        String name = controller.upload(file, "owner-1", "PRIVATE").getBody().get("url")
                .substring("/api/v1/media/".length());

        assertEquals(HttpStatus.NO_CONTENT, controller.delete(name, "admin-1", "ADMIN").getStatusCode());
    }

    @Test
    void missingOwnerHeaderIsRejected() throws Exception {
        MediaController controller = new MediaController(storage.toString());
        MockMultipartFile file = new MockMultipartFile(
                "file", "photo.png", "image/png",
                new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 1});

        assertThrows(IllegalArgumentException.class, () -> controller.upload(file, "", "PRIVATE"));
    }

    @Test
    void ownerCanDownloadPrivateMedia() throws Exception {
        MediaController controller = new MediaController(storage.toString());
        MockMultipartFile file = new MockMultipartFile("file", "photo.png", "image/png",
                new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 1});
        String name = controller.upload(file, "owner-1", "PRIVATE").getBody().get("url")
                .substring("/api/v1/media/".length());

        ResponseEntity<Resource> response = controller.download(name, "owner-1", "USER");

        assertEquals(HttpStatus.OK, response.getStatusCode());
    }

    @Test
    void anotherUserCannotDownloadPrivateMedia() throws Exception {
        MediaController controller = new MediaController(storage.toString());
        MockMultipartFile file = new MockMultipartFile("file", "photo.png", "image/png",
                new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 1});
        String name = controller.upload(file, "owner-1", "PRIVATE").getBody().get("url")
                .substring("/api/v1/media/".length());

        assertEquals(HttpStatus.FORBIDDEN,
                controller.download(name, "other-user", "USER").getStatusCode());
    }

    @Test
    void anonymousAndBlankUserCannotDownloadPrivateMedia() throws Exception {
        MediaController controller = new MediaController(storage.toString());
        MockMultipartFile file = new MockMultipartFile("file", "photo.png", "image/png",
                new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 1});
        String name = controller.upload(file, "owner-1", "PRIVATE").getBody().get("url")
                .substring("/api/v1/media/".length());

        assertEquals(HttpStatus.UNAUTHORIZED, controller.download(name, null, null).getStatusCode());
        assertEquals(HttpStatus.UNAUTHORIZED, controller.download(name, "", "USER").getStatusCode());
    }

    @Test
    void adminCanDownloadPrivateMedia() throws Exception {
        MediaController controller = new MediaController(storage.toString());
        MockMultipartFile file = new MockMultipartFile("file", "photo.png", "image/png",
                new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 1});
        String name = controller.upload(file, "owner-1", "PRIVATE").getBody().get("url")
                .substring("/api/v1/media/".length());

        assertEquals(HttpStatus.OK,
                controller.download(name, "admin-1", "ADMIN").getStatusCode());
    }

    @Test
    void publicMediaIsAnonymousAndLegacyMediaIsNotOpenedAutomatically() throws Exception {
        MediaController controller = new MediaController(storage.toString());
        MockMultipartFile file = new MockMultipartFile("file", "photo.png", "image/png",
                new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 1});
        String publicName = controller.upload(file, "owner-1", "PUBLIC").getBody().get("url")
                .substring("/api/v1/media/".length());

        assertEquals(HttpStatus.OK, controller.download(publicName, null, null).getStatusCode());

        java.nio.file.Files.write(storage.resolve("legacy.png"),
                new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 1});
        assertEquals(HttpStatus.NOT_FOUND, controller.download("legacy.png", null, null).getStatusCode());
    }

    @Test
    void deleteRemovesVisibilityMetadataAndMetadataFilesCannotBeDownloaded() throws Exception {
        MediaController controller = new MediaController(storage.toString());
        MockMultipartFile file = new MockMultipartFile("file", "photo.png", "image/png",
                new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 1});
        String name = controller.upload(file, "owner-1", "PUBLIC").getBody().get("url")
                .substring("/api/v1/media/".length());

        assertEquals(HttpStatus.NOT_FOUND,
                controller.download(name + ".visibility", null, null).getStatusCode());
        assertEquals(HttpStatus.NO_CONTENT, controller.delete(name, "owner-1", "USER").getStatusCode());
        assertFalse(java.nio.file.Files.exists(storage.resolve(name + ".visibility")));
    }

    @Test
    void s3StorageKeepsPrivateMediaOwnerScoped() throws Exception {
        com.example.recommendationservice.storage.ObjectStorageService objectStorage =
                org.mockito.Mockito.mock(com.example.recommendationservice.storage.ObjectStorageService.class);
        MediaController controller = new MediaController(storage.toString(), java.util.Optional.of(objectStorage));
        byte[] png = new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 1};
        MockMultipartFile file = new MockMultipartFile("file", "photo.png", "image/png", png);

        String key = controller.upload(file, "alice", "PRIVATE").getBody().get("url")
                .substring("/api/v1/media/".length());
        assertTrue(key.matches("^u-[a-f0-9]{64}-PRIVATE-[0-9a-fA-F-]+\\.png$"));

        org.mockito.Mockito.when(objectStorage.download(key)).thenReturn(java.util.Optional.of(
                new com.example.recommendationservice.storage.StoredObject(
                        () -> new java.io.ByteArrayInputStream(png), "image/png", png.length)));

        assertEquals(HttpStatus.UNAUTHORIZED, controller.download(key, null, null).getStatusCode());
        assertEquals(HttpStatus.FORBIDDEN, controller.download(key, "bob", "USER").getStatusCode());
        assertEquals(HttpStatus.OK, controller.download(key, "alice", "USER").getStatusCode());
        assertEquals(HttpStatus.OK, controller.download(key, "admin", "ADMIN").getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, controller.delete(key, "bob", "USER").getStatusCode());
        assertEquals(HttpStatus.NO_CONTENT, controller.delete(key, "alice", "USER").getStatusCode());
        org.mockito.Mockito.verify(objectStorage).delete(key);
    }

    @Test
    void s3PublicMediaCanBeReadAnonymouslyButLegacyKeysAreClosed() throws Exception {
        com.example.recommendationservice.storage.ObjectStorageService objectStorage =
                org.mockito.Mockito.mock(com.example.recommendationservice.storage.ObjectStorageService.class);
        MediaController controller = new MediaController(storage.toString(), java.util.Optional.of(objectStorage));
        byte[] png = new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 1};
        MockMultipartFile file = new MockMultipartFile("file", "photo.png", "image/png", png);

        String key = controller.upload(file, "alice", "PUBLIC").getBody().get("url")
                .substring("/api/v1/media/".length());
        org.mockito.Mockito.when(objectStorage.download(key)).thenReturn(java.util.Optional.of(
                new com.example.recommendationservice.storage.StoredObject(
                        () -> new java.io.ByteArrayInputStream(png), "image/png", png.length)));

        assertEquals(HttpStatus.OK, controller.download(key, null, null).getStatusCode());
        assertEquals(HttpStatus.NOT_FOUND, controller.download("legacy-file.png", null, null).getStatusCode());
    }

    @Test
    void localStorageUsesOpaqueServerGeneratedNamesInsteadOfOriginalFilename() throws Exception {
        MediaController controller = new MediaController(storage.toString());
        byte[] png = new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 1};
        MockMultipartFile file = new MockMultipartFile(
                "file", "../../private/important.png", "image/png", png);

        String name = controller.upload(file, "owner-1", "PRIVATE").getBody().get("url")
                .substring("/api/v1/media/".length());

        assertTrue(name.matches("^[a-f0-9]{32}\\.png$"));
        assertFalse(name.contains("important"));
        assertTrue(java.nio.file.Files.exists(storage.resolve(name)));
    }

    @Test
    void repeatedS3UploadWithSameIdempotencyKeyUsesTheSameObjectKey() throws Exception {
        ObjectStorageService objectStorage = mock(ObjectStorageService.class);
        MediaUploadReceiptRepository receipts = mock(MediaUploadReceiptRepository.class);
        AtomicReference<MediaUploadReceipt> saved = new AtomicReference<>();
        AtomicReference<StoredObject> storedObject = new AtomicReference<>();
        when(receipts.findByOwnerHashAndIdempotencyKey(anyString(), anyString()))
                .thenAnswer(invocation -> Optional.ofNullable(saved.get()));
        when(receipts.saveAndFlush(any(MediaUploadReceipt.class))).thenAnswer(invocation -> {
            MediaUploadReceipt receipt = invocation.getArgument(0);
            saved.set(receipt);
            return receipt;
        });
        byte[] png = new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a};
        when(objectStorage.download(anyString())).thenAnswer(invocation ->
                Optional.ofNullable(storedObject.get()));
        doAnswer(invocation -> {
            storedObject.set(new StoredObject(() -> new ByteArrayInputStream(png), "image/png", png.length));
            return null;
        }).when(objectStorage).upload(anyString(), any(), anyLong(), anyString());
        MediaController controller = new MediaController(storage.toString(), Optional.of(objectStorage), Optional.of(receipts));
        MockMultipartFile file = new MockMultipartFile("file", "photo.png", "image/png", png);

        String first = controller.upload(file, "alice", "PRIVATE", "upload-1").getBody().get("url");
        String retry = controller.upload(file, "alice", "PRIVATE", "upload-1").getBody().get("url");

        assertEquals(first, retry);
        verify(objectStorage, times(1)).upload(anyString(), any(), anyLong(), anyString());
    }

    @Test
    void sameIdempotencyKeyWithDifferentPayloadIsRejected() throws Exception {
        ObjectStorageService objectStorage = mock(ObjectStorageService.class);
        MediaUploadReceiptRepository receipts = mock(MediaUploadReceiptRepository.class);
        AtomicReference<MediaUploadReceipt> saved = new AtomicReference<>();
        when(receipts.findByOwnerHashAndIdempotencyKey(anyString(), anyString()))
                .thenAnswer(invocation -> Optional.ofNullable(saved.get()));
        when(receipts.saveAndFlush(any(MediaUploadReceipt.class))).thenAnswer(invocation -> {
            MediaUploadReceipt receipt = invocation.getArgument(0);
            saved.set(receipt);
            return receipt;
        });
        when(objectStorage.download(anyString())).thenReturn(Optional.empty());
        MediaController controller = new MediaController(storage.toString(), Optional.of(objectStorage), Optional.of(receipts));
        byte[] png = new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a};
        MockMultipartFile first = new MockMultipartFile("file", "photo.png", "image/png", png);
        MockMultipartFile different = new MockMultipartFile("file", "other.png", "image/png",
                new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 1});

        controller.upload(first, "alice", "PRIVATE", "upload-1");

        assertThrows(IllegalStateException.class, () -> controller.upload(different, "alice", "PRIVATE", "upload-1"));
        verify(objectStorage, times(1)).upload(anyString(), any(), anyLong(), anyString());
    }

    @Test
    void retryAfterReceiptPersistenceFailureFindsExistingS3Object() throws Exception {
        ObjectStorageService objectStorage = mock(ObjectStorageService.class);
        MediaUploadReceiptRepository receipts = mock(MediaUploadReceiptRepository.class);
        AtomicInteger saveAttempts = new AtomicInteger();
        AtomicReference<MediaUploadReceipt> saved = new AtomicReference<>();
        when(receipts.findByOwnerHashAndIdempotencyKey(anyString(), anyString()))
                .thenAnswer(invocation -> Optional.ofNullable(saved.get()));
        when(objectStorage.download(anyString())).thenReturn(Optional.empty(),
                Optional.of(new StoredObject(() -> new ByteArrayInputStream(
                        new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a}), "image/png", 8)));
        when(receipts.saveAndFlush(any(MediaUploadReceipt.class))).thenAnswer(invocation -> {
            if (saveAttempts.getAndIncrement() == 0) {
                throw new DataAccessResourceFailureException("temporary receipt store failure");
            }
            MediaUploadReceipt receipt = invocation.getArgument(0);
            saved.set(receipt);
            return receipt;
        });
        MediaController controller = new MediaController(storage.toString(), Optional.of(objectStorage), Optional.of(receipts));
        byte[] png = new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a};
        MockMultipartFile file = new MockMultipartFile("file", "photo.png", "image/png", png);

        assertThrows(DataAccessResourceFailureException.class,
                () -> controller.upload(file, "alice", "PRIVATE", "retry-after-db-failure"));
        String retry = controller.upload(file, "alice", "PRIVATE", "retry-after-db-failure").getBody().get("url");

        assertTrue(retry.startsWith("/api/v1/media/"));
        verify(objectStorage, times(1)).upload(anyString(), any(), anyLong(), anyString());
        verify(objectStorage, times(2)).download(anyString());
    }


    @Test
    void localIdempotentUploadReusesObjectAndReceiptAcrossRetries() throws Exception {
        MediaUploadReceiptRepository receipts = mock(MediaUploadReceiptRepository.class);
        java.util.concurrent.atomic.AtomicReference<MediaUploadReceipt> saved =
                new java.util.concurrent.atomic.AtomicReference<>();
        when(receipts.findByOwnerHashAndIdempotencyKey(anyString(), anyString()))
                .thenAnswer(invocation -> java.util.Optional.ofNullable(saved.get()));
        when(receipts.saveAndFlush(any(MediaUploadReceipt.class))).thenAnswer(invocation -> {
            MediaUploadReceipt receipt = invocation.getArgument(0);
            saved.set(receipt);
            return receipt;
        });
        MediaController controller = new MediaController(
                storage.toString(), java.util.Optional.empty(), java.util.Optional.of(receipts));
        byte[] png = new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a};
        MockMultipartFile file = new MockMultipartFile("file", "photo.png", "image/png", png);

        String first = controller.upload(file, "alice", "PRIVATE", "local-retry-1").getBody().get("url");
        String retry = controller.upload(file, "alice", "PRIVATE", "local-retry-1").getBody().get("url");

        assertEquals(first, retry);
        String key = first.substring("/api/v1/media/".length());
        assertTrue(java.nio.file.Files.isRegularFile(storage.resolve(key)));
        verify(receipts, times(1)).saveAndFlush(any(MediaUploadReceipt.class));
    }

    @Test
    void deletingMediaAlsoDeletesItsIdempotencyReceipt() throws Exception {
        ObjectStorageService objectStorage = mock(ObjectStorageService.class);
        MediaUploadReceiptRepository receipts = mock(MediaUploadReceiptRepository.class);
        java.util.concurrent.atomic.AtomicReference<MediaUploadReceipt> saved =
                new java.util.concurrent.atomic.AtomicReference<>();
        when(receipts.findByOwnerHashAndIdempotencyKey(anyString(), anyString()))
                .thenAnswer(invocation -> java.util.Optional.ofNullable(saved.get()));
        when(receipts.saveAndFlush(any(MediaUploadReceipt.class))).thenAnswer(invocation -> {
            MediaUploadReceipt receipt = invocation.getArgument(0);
            saved.set(receipt);
            return receipt;
        });
        MediaController controller = new MediaController(
                storage.toString(), java.util.Optional.of(objectStorage), java.util.Optional.of(receipts));
        byte[] png = new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a};
        MockMultipartFile file = new MockMultipartFile("file", "photo.png", "image/png", png);
        String key = controller.upload(file, "alice", "PRIVATE", "s3-delete-receipt")
                .getBody().get("url").substring("/api/v1/media/".length());

        assertEquals(HttpStatus.NO_CONTENT,
                controller.delete(key, "alice", "USER").getStatusCode());
        verify(receipts).deleteByObjectKey(key);
    }

}
