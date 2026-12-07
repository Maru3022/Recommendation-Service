package com.example.recommendationservice.controller;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import com.example.recommendationservice.storage.ObjectStorageService;
import com.example.recommendationservice.storage.StoredObject;
import com.example.recommendationservice.storage.MediaStorageException;
import com.example.recommendationservice.model.MediaUploadReceipt;
import com.example.recommendationservice.repository.MediaUploadReceiptRepository;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import org.springframework.dao.DataAccessResourceFailureException;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;
import org.mockito.ArgumentCaptor;

class MediaControllerTest {

    @TempDir
    Path storage;

    @Test
    void repeatedUploadWithIdempotencyKeyUsesTheSameObjectKey() throws Exception {
        ObjectStorageService objectStorage = mock(ObjectStorageService.class);
        MediaController controller = new MediaController(
                storage.toString(), Optional.of(objectStorage), Optional.empty());
        byte[] content = new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a};
        MockMultipartFile file = new MockMultipartFile("file", "photo.png", "image/png", content);

        var first = controller.upload("alice", file, "upload-1");
        var retry = controller.upload("alice", file, "upload-1");

        String firstKey = first.getBody().get("url").substring("/api/v1/media/".length());
        String retryKey = retry.getBody().get("url").substring("/api/v1/media/".length());
        assertEquals(firstKey, retryKey);
        verify(objectStorage, times(1)).upload(eq(firstKey), any(InputStream.class), eq(8L), eq("image/png"));
    }

    @Test
    void uploadRecoversAfterReceiptPersistenceFailureAndControllerRestart() throws Exception {
        ObjectStorageService objectStorage = mock(ObjectStorageService.class);
        MediaUploadReceiptRepository receipts = mock(MediaUploadReceiptRepository.class);
        AtomicInteger saves = new AtomicInteger();
        when(receipts.findByOwnerHashAndIdempotencyKey(anyString(), anyString()))
                .thenReturn(Optional.empty());
        doAnswer(invocation -> {
            if (saves.getAndIncrement() == 0) {
                throw new DataAccessResourceFailureException("database temporarily unavailable");
            }
            return invocation.getArgument(0);
        }).when(receipts).save(any(MediaUploadReceipt.class));
        when(objectStorage.download(anyString())).thenReturn(
                Optional.empty(),
                Optional.of(new StoredObject(
                        () -> new ByteArrayInputStream(new byte[]{1}), "image/png", 1)));
        MediaController controller = new MediaController(
                storage.toString(), Optional.of(objectStorage), Optional.of(receipts));
        MockMultipartFile file = new MockMultipartFile(
                "file", "photo.png", "image/png",
                new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a});

        assertThrows(DataAccessResourceFailureException.class,
                () -> controller.upload("alice", file, "retry-after-db-failure"));
        MediaController restartedController = new MediaController(
                storage.toString(), Optional.of(objectStorage), Optional.of(receipts));
        var retry = restartedController.upload("alice", file, "retry-after-db-failure");

        assertEquals(201, retry.getStatusCode().value());
        verify(objectStorage, times(1)).upload(anyString(), any(InputStream.class), anyLong(), anyString());
        verify(objectStorage, times(2)).download(anyString());
    }

    @Test
    void receiptIdFitsColumnForMaximumLengthIdempotencyKey() throws Exception {
        MediaUploadReceiptRepository receipts = mock(MediaUploadReceiptRepository.class);
        when(receipts.findByOwnerHashAndIdempotencyKey(anyString(), anyString()))
                .thenReturn(Optional.empty());
        doAnswer(invocation -> invocation.getArgument(0))
                .when(receipts).save(any(MediaUploadReceipt.class));
        MediaController controller = new MediaController(
                storage.toString(), Optional.empty(), Optional.of(receipts));
        MockMultipartFile file = new MockMultipartFile(
                "file", "photo.png", "image/png",
                new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a});

        controller.upload("alice", file, "k".repeat(128));

        ArgumentCaptor<MediaUploadReceipt> receipt =
                ArgumentCaptor.forClass(MediaUploadReceipt.class);
        verify(receipts).save(receipt.capture());
        assertNotNull(receipt.getValue().getReceiptId());
        assertTrue(receipt.getValue().getReceiptId().length() <= 128);
    }

    @Test
    void sameIdempotencyKeyWithDifferentPayloadIsRejected() throws Exception {
        ObjectStorageService objectStorage = mock(ObjectStorageService.class);
        MediaController controller = new MediaController(
                storage.toString(), Optional.of(objectStorage), Optional.empty());
        byte[] first = new byte[]{
                (byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0x01};
        byte[] second = new byte[]{
                (byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0x02};
        MockMultipartFile firstFile = new MockMultipartFile("file", "photo.png", "image/png", first);
        MockMultipartFile secondFile = new MockMultipartFile("file", "photo.png", "image/png", second);

        controller.upload("alice", firstFile, "same-key");

        assertThrows(IllegalStateException.class,
                () -> controller.upload("alice", secondFile, "same-key"));
        verify(objectStorage, times(1)).upload(anyString(), any(InputStream.class), anyLong(), anyString());
    }

    @Test
    void publicVisibilityIsCreatedOnlyByServerPublicRoute() throws Exception {
        ObjectStorageService objectStorage = mock(ObjectStorageService.class);
        MediaController controller = new MediaController(
                storage.toString(), Optional.of(objectStorage), Optional.empty());
        byte[] content = new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a};
        MockMultipartFile file = new MockMultipartFile("file", "photo.png", "image/png", content);

        var privateResult = controller.upload("alice", file);
        var publicResult = controller.uploadPublic("alice", file, "public-upload-1");

        assertEquals("PRIVATE", privateResult.getBody().get("visibility"));
        assertEquals("PUBLIC", publicResult.getBody().get("visibility"));
    }

    @Test
    void adminCanDeleteMediaAndRepeatedDeleteIsSafe() throws Exception {
        ObjectStorageService objectStorage = mock(ObjectStorageService.class);
        MediaController controller = new MediaController(storage.toString(), Optional.of(objectStorage));
        MockMultipartFile file = new MockMultipartFile(
                "file", "photo.png", "image/png",
                new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a});
        String key = controller.upload("alice", file).getBody().get("url")
                .substring("/api/v1/media/".length());

        assertEquals(204, controller.delete("admin", "ADMIN", key).getStatusCode().value());
        assertEquals(204, controller.delete("admin", "ADMIN", key).getStatusCode().value());
        verify(objectStorage, times(2)).delete(key);
    }

    @Test
    void storageFailureIsReportedAsUnavailable() throws Exception {
        ObjectStorageService objectStorage = mock(ObjectStorageService.class);
        doThrow(new MediaStorageException("S3 unavailable",
                new java.io.IOException("connection refused")))
                .when(objectStorage).upload(anyString(), any(InputStream.class), anyLong(), anyString());
        MediaController controller = new MediaController(storage.toString(), Optional.of(objectStorage));
        MockMultipartFile file = new MockMultipartFile(
                "file", "photo.png", "image/png",
                new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a});

        assertThrows(MediaStorageException.class,
                () -> controller.upload("alice", file, "upload-storage-failure"));
    }

    @Test
    void uploadRejectsActiveSvgContent() throws Exception {
        MediaController controller = new MediaController(storage.toString());
        MockMultipartFile file = new MockMultipartFile(
                "file", "payload.svg", "image/svg+xml",
                "<svg xmlns=\"http://www.w3.org/2000/svg\"><script>alert(1)</script></svg>".getBytes());

        assertThrows(IllegalArgumentException.class, () -> controller.upload("user-1", file));
    }

    @Test
    void uploadRejectsHtmlDisguisedAsImage() throws Exception {
        MediaController controller = new MediaController(storage.toString());
        MockMultipartFile file = new MockMultipartFile(
                "file", "photo.png", "image/png", "<script>alert(1)</script>".getBytes());

        assertThrows(IllegalArgumentException.class, () -> controller.upload("user-1", file));
    }

    @Test
    void s3UploadKeepsPublicHttpMediaUrlAndScopesObjectToOwner() throws Exception {
        ObjectStorageService objectStorage = mock(ObjectStorageService.class);
        MediaController controller = new MediaController(storage.toString(), Optional.of(objectStorage));
        MockMultipartFile file = new MockMultipartFile(
                "file", "photo.png", "image/png",
                new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a});

        var response = controller.upload("alice", file);

        String url = response.getBody().get("url");
        assertEquals(201, response.getStatusCode().value());
        assertEquals(true, url.startsWith("/api/v1/media/u-"));
        assertEquals(false, url.startsWith("s3://"));
        verify(objectStorage).upload(
                eq(url.substring("/api/v1/media/".length())),
                any(java.io.InputStream.class),
                eq(8L),
                eq("image/png"));
    }

    @Test
    void deleteDoesNotAllowAnotherUserToDeleteMedia() throws Exception {
        ObjectStorageService objectStorage = mock(ObjectStorageService.class);
        MediaController controller = new MediaController(storage.toString(), Optional.of(objectStorage));
        MockMultipartFile file = new MockMultipartFile(
                "file", "photo.png", "image/png",
                new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a});
        String uploadedUrl = controller.upload("alice", file).getBody().get("url");
        String key = uploadedUrl.substring("/api/v1/media/".length());

        var response = controller.delete("bob", key);

        assertEquals(404, response.getStatusCode().value());
        verify(objectStorage, never()).delete(anyString());
    }

    @Test
    void deleteAllowsTheOwnerToRemoveMedia() throws Exception {
        ObjectStorageService objectStorage = mock(ObjectStorageService.class);
        MediaController controller = new MediaController(storage.toString(), Optional.of(objectStorage));
        MockMultipartFile file = new MockMultipartFile(
                "file", "photo.png", "image/png",
                new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a});
        String uploadedUrl = controller.upload("alice", file).getBody().get("url");
        String key = uploadedUrl.substring("/api/v1/media/".length());

        var response = controller.delete("alice", key);

        assertEquals(204, response.getStatusCode().value());
        verify(objectStorage).delete(key);
    }

    @Test
    void streamsS3DownloadWithoutChangingTheMediaHttpContract() throws Exception {
        ObjectStorageService objectStorage = mock(ObjectStorageService.class);
        MediaController controller = new MediaController(storage.toString(), Optional.of(objectStorage));
        byte[] content = new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a};
        String publicKey = "u-public-PUBLIC-media.png";
        when(objectStorage.download(publicKey)).thenReturn(Optional.of(new StoredObject(
                () -> new ByteArrayInputStream(content),
                "image/png",
                content.length)));

        var response = controller.download(publicKey);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        StreamingResponseBody body = response.getBody();
        body.writeTo(output);

        assertEquals(200, response.getStatusCode().value());
        assertEquals(content.length, response.getHeaders().getContentLength());
        assertArrayEquals(content, output.toByteArray());
    }

    @Test
    void streamsLocalMediaDownload() throws Exception {
        MediaController controller = new MediaController(storage.toString());
        byte[] content = new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a};
        MockMultipartFile file = new MockMultipartFile(
                "file", "photo.png", "image/png", content);
        String url = controller.upload("alice", file).getBody().get("url");
        String name = url.substring("/api/v1/media/".length());

        var response = controller.download(name, "alice", "USER");
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        response.getBody().writeTo(output);

        assertEquals(200, response.getStatusCode().value());
        assertArrayEquals(content, output.toByteArray());
    }

    @Test
    void stripsPathComponentsFromClientSuppliedUploadFilename() throws Exception {
        MediaController controller = new MediaController(storage.toString());
        byte[] content = new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a};
        MockMultipartFile file = new MockMultipartFile(
                "file", "../../secret.png", "image/png", content);

        String url = controller.upload("alice", file).getBody().get("url");
        String storedName = url.substring("/api/v1/media/".length());

        assertTrue(storedName.endsWith(".png"));
        assertFalse(storedName.contains("secret"));
        assertFalse(storedName.contains(".."));
        assertTrue(java.nio.file.Files.isRegularFile(storage.resolve(storedName)));
    }

    @Test
    void privateS3DownloadRequiresOwnerOrAdmin() throws Exception {
        ObjectStorageService objectStorage = mock(ObjectStorageService.class);
        MediaController controller = new MediaController(storage.toString(), Optional.of(objectStorage));
        byte[] content = new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a};
        MockMultipartFile file = new MockMultipartFile("file", "photo.png", "image/png", content);

        String key = controller.upload("alice", file).getBody().get("url")
                .substring("/api/v1/media/".length());
        when(objectStorage.download(key)).thenReturn(Optional.of(new StoredObject(
                () -> new ByteArrayInputStream(content), "image/png", content.length)));

        assertEquals(401, controller.download(key, null, null).getStatusCode().value());
        assertEquals(403, controller.download(key, "bob", "USER").getStatusCode().value());
        assertEquals(200, controller.download(key, "alice", "USER").getStatusCode().value());
        assertEquals(200, controller.download(key, "admin", "ADMIN").getStatusCode().value());
    }

    @Test
    void publicS3DownloadIsAnonymousButLegacyKeyIsClosed() throws Exception {
        ObjectStorageService objectStorage = mock(ObjectStorageService.class);
        MediaController controller = new MediaController(storage.toString(), Optional.of(objectStorage));
        byte[] content = new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a};
        String publicKey = "u-public-PUBLIC-photo.png";
        when(objectStorage.download(publicKey)).thenReturn(Optional.of(new StoredObject(
                () -> new ByteArrayInputStream(content), "image/png", content.length)));

        assertEquals(200, controller.download(publicKey, null, null).getStatusCode().value());
        assertEquals(404, controller.download("legacy-photo.png", null, null).getStatusCode().value());
    }
}
