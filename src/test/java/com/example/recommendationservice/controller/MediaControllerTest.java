package com.example.recommendationservice.controller;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import com.example.recommendationservice.storage.ObjectStorageService;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.file.Path;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

class MediaControllerTest {

    @TempDir
    Path storage;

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
                any(byte[].class),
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
}
