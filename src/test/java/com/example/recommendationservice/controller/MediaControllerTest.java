package com.example.recommendationservice.controller;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import org.springframework.http.HttpStatus;

class MediaControllerTest {

    @TempDir
    Path storage;

    @Test
    void uploadRejectsActiveSvgContent() throws Exception {
        MediaController controller = new MediaController(storage.toString());
        MockMultipartFile file = new MockMultipartFile(
                "file", "payload.svg", "image/svg+xml",
                "<svg xmlns=\"http://www.w3.org/2000/svg\"><script>alert(1)</script></svg>".getBytes());

        assertThrows(IllegalArgumentException.class, () -> controller.upload(file, "user-1"));
    }

    @Test
    void uploadRejectsHtmlDisguisedAsImage() throws Exception {
        MediaController controller = new MediaController(storage.toString());
        MockMultipartFile file = new MockMultipartFile(
                "file", "photo.png", "image/png", "<script>alert(1)</script>".getBytes());

        assertThrows(IllegalArgumentException.class, () -> controller.upload(file, "user-1"));
    }

    @Test
    void ownerCanDeleteUploadedMedia() throws Exception {
        MediaController controller = new MediaController(storage.toString());
        MockMultipartFile file = new MockMultipartFile(
                "file", "photo.png", "image/png",
                new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 1});

        var uploaded = controller.upload(file, "owner-1");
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

        String name = controller.upload(file, "owner-1").getBody().get("url")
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

        String name = controller.upload(file, "owner-1").getBody().get("url")
                .substring("/api/v1/media/".length());

        assertEquals(HttpStatus.NO_CONTENT, controller.delete(name, "admin-1", "ADMIN").getStatusCode());
    }

    @Test
    void missingOwnerHeaderIsRejected() throws Exception {
        MediaController controller = new MediaController(storage.toString());
        MockMultipartFile file = new MockMultipartFile(
                "file", "photo.png", "image/png",
                new byte[]{(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 1});

        assertThrows(IllegalArgumentException.class, () -> controller.upload(file, ""));
    }
}
