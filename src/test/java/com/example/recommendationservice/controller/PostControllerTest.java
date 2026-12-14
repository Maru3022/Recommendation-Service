package com.example.recommendationservice.controller;

import com.example.recommendationservice.model.CreatePostRequest;
import com.example.recommendationservice.model.PostAction;
import com.example.recommendationservice.model.PostDoc;
import com.example.recommendationservice.model.TrackActionRequest;
import com.example.recommendationservice.service.PostActionService;
import com.example.recommendationservice.service.PostService;
import com.example.recommendationservice.service.PostVisibilityPolicy;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import org.mockito.ArgumentCaptor;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PostControllerTest {

    @Mock private PostService postService;
    @Mock private PostActionService postActionService;
    @Mock private PostVisibilityPolicy visibilityPolicy;

    @InjectMocks
    private PostController postController;

    private PostDoc testPost;

    @BeforeEach
    void setUp() {
        testPost = new PostDoc();
        testPost.setId("post1");
        testPost.setAuthorId("author1");
        testPost.setText("Test post");
        testPost.setCreatedAt(Instant.now());
    }

    @Test
    void createPost_returnsCreatedPost() {
        CreatePostRequest request = CreatePostRequest.builder()
                .authorId("attacker-controlled-id")
                .authorDisplayName("Author One")
                .text("Test post")
                .postType("POST")
                .category("FITNESS")
                .visibility("PUBLIC")
                .build();

        when(postService.createPost(any(CreatePostRequest.class))).thenReturn(testPost);

        ResponseEntity<PostDoc> result = postController.createPost("author1", request);

        assertThat(result.getStatusCode().value()).isEqualTo(201);
        assertThat(result.getBody()).isNotNull();
        assertThat(result.getBody().getId()).isEqualTo("post1");

        ArgumentCaptor<CreatePostRequest> requestCaptor =
                ArgumentCaptor.forClass(CreatePostRequest.class);
        verify(postService).createPost(requestCaptor.capture());
        assertThat(requestCaptor.getValue().getAuthorId()).isEqualTo("author1");
    }

    @Test
    void getPost_returnsPost() {
        when(postService.getPost("post1")).thenReturn(Optional.of(testPost));
        when(visibilityPolicy.canView(testPost, "author1")).thenReturn(true);

        ResponseEntity<PostDoc> result = postController.getPost("author1", "post1");

        assertThat(result.getBody()).isNotNull();
        assertThat(result.getBody().getId()).isEqualTo("post1");
    }

    @Test
    void getPost_returnsNotFoundWhenMissing() {
        when(postService.getPost("post1")).thenReturn(Optional.empty());

        ResponseEntity<PostDoc> result = postController.getPost("author1", "post1");

        assertThat(result.getStatusCode().value()).isEqualTo(404);
    }

    @Test
    void getPost_returnsNotFoundWhenViewerCannotSeePrivatePost() {
        testPost.setVisibility("PRIVATE");
        when(postService.getPost("post1")).thenReturn(Optional.of(testPost));
        when(visibilityPolicy.canView(testPost, "stranger")).thenReturn(false);

        ResponseEntity<PostDoc> result = postController.getPost("stranger", "post1");

        assertThat(result.getStatusCode().value()).isEqualTo(404);
    }

    @Test
    void deletePost_returnsNoContentWhenAuthorised() {
        when(postService.deletePost("post1", "author1")).thenReturn(true);

        ResponseEntity<Void> result = postController.deletePost("post1", "author1");

        assertThat(result.getStatusCode().value()).isEqualTo(204);
    }

    @Test
    void deletePost_returnsForbiddenWhenNotAuthor() {
        when(postService.deletePost("post1", "other-user")).thenReturn(false);
        when(postService.getPost("post1")).thenReturn(Optional.of(testPost));

        ResponseEntity<Void> result = postController.deletePost("post1", "other-user");

        assertThat(result.getStatusCode().value()).isEqualTo(403);
    }

    @Test
    void deletePost_returnsNotFoundWhenPostDoesNotExist() {
        when(postService.deletePost("missing", "author1")).thenReturn(false);
        when(postService.getPost("missing")).thenReturn(Optional.empty());

        ResponseEntity<Void> result = postController.deletePost("missing", "author1");

        assertThat(result.getStatusCode().value()).isEqualTo(404);
    }

    @Test
    void getUserHistory_usesAuthenticatedUserId() {
        PostAction action = PostAction.builder()
                .userId("user1")
                .postId("post1")
                .actionType(PostAction.ActionType.LIKE)
                .build();
        when(postActionService.getUserActionHistory("user1")).thenReturn(java.util.List.of(action));

        ResponseEntity<java.util.List<PostAction>> result = postController.getUserHistory("user1");

        assertThat(result.getStatusCode().value()).isEqualTo(200);
        assertThat(result.getBody()).containsExactly(action);
        verify(postActionService).getUserActionHistory("user1");
    }

    @Test
    void trackAction_returnsTrackedAction() {
        TrackActionRequest request = new TrackActionRequest("attacker-controlled-id", "LIKE");
        PostAction action = PostAction.builder()
                .userId("user1")
                .postId("post1")
                .actionType(PostAction.ActionType.LIKE)
                .build();
        when(postActionService.trackAction("user1", "post1", "LIKE")).thenReturn(action);

        ResponseEntity<PostAction> result = postController.trackAction("post1", "user1", request);

        assertThat(result.getBody()).isNotNull();
        assertThat(result.getBody().getActionType()).isEqualTo(PostAction.ActionType.LIKE);
        assertThat(result.getBody().getUserId()).isEqualTo("user1");
        assertThat(result.getBody().getPostId()).isEqualTo("post1");
        verify(postActionService).trackAction("user1", "post1", "LIKE");
    }
}
