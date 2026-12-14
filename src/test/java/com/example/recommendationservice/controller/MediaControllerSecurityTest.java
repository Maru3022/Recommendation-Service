package com.example.recommendationservice.controller;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.server.ResponseStatusException;
import com.example.recommendationservice.model.PostDoc;
import com.example.recommendationservice.repository.PostSearchRepository;
import com.example.recommendationservice.service.PostVisibilityPolicy;
import com.example.recommendationservice.service.SocialGraphService;
import java.util.List;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MediaControllerSecurityTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void privateDocumentsAreOnlyReadableByTheUploadingUser() throws Exception {
        String ownerId = UUID.randomUUID().toString();
        String otherUserId = UUID.randomUUID().toString();
        var controller = new MediaController(temporaryDirectory.toString());
        var upload = new MockMultipartFile(
                "file", "private-contract.pdf", "application/pdf",
                "%PDF-1.7\nprivate".getBytes(StandardCharsets.UTF_8));

        var uploaded = controller.upload(ownerId, upload);
        String url = uploaded.getBody().get("url");
        String name = url.substring(url.lastIndexOf('/') + 1);

        assertEquals(404, controller.download(name, otherUserId).getStatusCode().value());
        assertEquals(200, controller.download(name, ownerId).getStatusCode().value());
        assertThrows(ResponseStatusException.class, () -> controller.download(name, null));
        assertTrue(temporaryDirectory.resolve("private").resolve(ownerId).resolve(name).toFile().exists());
    }

    @Test
    void imageUploadsArePrivateByDefaultAndOwnerOnly() throws Exception {
        String ownerId = UUID.randomUUID().toString();
        String otherUserId = UUID.randomUUID().toString();
        var controller = new MediaController(temporaryDirectory.toString());
        byte[] pngHeader = new byte[]{
                (byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a
        };
        var upload = new MockMultipartFile("file", "post-image.png", "image/png", pngHeader);

        // The overload used here intentionally defaults to PRIVATE.
        var uploaded = controller.upload(ownerId, upload);
        String url = uploaded.getBody().get("url");
        String name = url.substring(url.lastIndexOf('/') + 1);

        assertEquals(200, controller.download(name, ownerId).getStatusCode().value());
        assertEquals(404, controller.download(name, otherUserId).getStatusCode().value());
        assertThrows(ResponseStatusException.class, () -> controller.download(name, null));
        assertTrue(temporaryDirectory.resolve("private").resolve(ownerId).resolve(name).toFile().exists());
        assertTrue(!temporaryDirectory.resolve("public").resolve(name).toFile().exists());
    }

    @Test
    void imageAccessFollowsPublicPostVisibilityAfterUpload() throws Exception {
        String ownerId = UUID.randomUUID().toString();
        String otherUserId = UUID.randomUUID().toString();
        PostSearchRepository posts = mock(PostSearchRepository.class);
        var graph = mock(SocialGraphService.class);
        var policy = new PostVisibilityPolicy(graph);
        var controller = new MediaController(temporaryDirectory.toString(), posts, policy);
        byte[] pngHeader = new byte[]{
                (byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a
        };
        var upload = new MockMultipartFile("file", "post-image.png", "image/png", pngHeader);

        var uploaded = controller.upload(ownerId, upload);
        String url = uploaded.getBody().get("url");
        String name = url.substring(url.lastIndexOf('/') + 1);
        PostDoc publicPost = new PostDoc();
        publicPost.setAuthorId(ownerId);
        publicPost.setVisibility("PUBLIC");
        publicPost.setMediaUrls(List.of(url));
        when(posts.findByMediaUrlsContaining(url)).thenReturn(List.of(publicPost));

        assertEquals(200, controller.download(name, otherUserId).getStatusCode().value());
        assertThrows(ResponseStatusException.class, () -> controller.download(name, null));
    }

    @Test
    void imageAccessFollowsFollowersOnlyPostVisibility() throws Exception {
        String ownerId = UUID.randomUUID().toString();
        String followerId = UUID.randomUUID().toString();
        String strangerId = UUID.randomUUID().toString();
        PostSearchRepository posts = mock(PostSearchRepository.class);
        var graph = mock(SocialGraphService.class);
        when(graph.isFollowing(followerId, ownerId)).thenReturn(true);
        var policy = new PostVisibilityPolicy(graph);
        var controller = new MediaController(temporaryDirectory.toString(), posts, policy);
        byte[] pngHeader = new byte[]{
                (byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a
        };
        var upload = new MockMultipartFile("file", "post-image.png", "image/png", pngHeader);

        var uploaded = controller.upload(ownerId, upload);
        String url = uploaded.getBody().get("url");
        String name = url.substring(url.lastIndexOf('/') + 1);
        PostDoc followersPost = new PostDoc();
        followersPost.setAuthorId(ownerId);
        followersPost.setVisibility("FOLLOWERS_ONLY");
        followersPost.setMediaUrls(List.of(url));
        when(posts.findByMediaUrlsContaining(url)).thenReturn(List.of(followersPost));

        assertEquals(200, controller.download(name, followerId).getStatusCode().value());
        assertEquals(404, controller.download(name, strangerId).getStatusCode().value());
    }

    @Test
    void rejectsNonCanonicalOrInvalidUploaderIdentity() throws Exception {
        var controller = new MediaController(temporaryDirectory.toString());
        var upload = new MockMultipartFile(
                "file", "private.txt", "text/plain", "private".getBytes(StandardCharsets.UTF_8));
        assertThrows(IllegalArgumentException.class, () -> controller.upload("not-a-uuid", upload));
    }

    @Test
    void rejectsPathTraversalDuringDownload() throws Exception {
        var controller = new MediaController(temporaryDirectory.toString());
        assertEquals(404, controller.download("../secret.pdf", UUID.randomUUID().toString())
                .getStatusCode().value());
    }
}
