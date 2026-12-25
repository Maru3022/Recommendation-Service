package com.example.recommendationservice.service;

import com.example.recommendationservice.model.PostDoc;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PostVisibilityPolicyTest {
    @Test void appliesPublicFollowersAndPrivateForTwoUsers() {
        var graph = mock(SocialGraphService.class);
        when(graph.isFollowing("follower", "author")).thenReturn(true);
        var policy = new PostVisibilityPolicy(graph);
        PostDoc publicPost = post("PUBLIC"), followers = post("FOLLOWERS"), privatePost = post("PRIVATE");
        assertEquals(List.of(publicPost, followers), policy.visibleTo(List.of(publicPost, followers, privatePost), "follower"));
        assertEquals(List.of(publicPost), policy.visibleTo(List.of(publicPost, followers, privatePost), "stranger"));
        assertEquals(3, policy.visibleTo(List.of(publicPost, followers, privatePost), "author").size());
    }
    @Test
    void treatsFollowersOnlyAsFollowersRestrictedVisibility() {
        var graph = mock(SocialGraphService.class);
        when(graph.isFollowing("follower", "author")).thenReturn(true);
        var policy = new PostVisibilityPolicy(graph);
        PostDoc followersOnly = post("FOLLOWERS_ONLY");

        assertTrue(policy.canView(followersOnly, "follower"));
        assertFalse(policy.canView(followersOnly, "stranger"));
        assertTrue(policy.canView(followersOnly, "author"));
    }

    @Test
    void deniesPostsWithMissingVisibilityToNonOwners() {
        var graph = mock(SocialGraphService.class);
        var policy = new PostVisibilityPolicy(graph);
        PostDoc legacyPost = post(null);

        assertFalse(policy.canView(legacyPost, "stranger"));
        assertTrue(policy.canView(legacyPost, "author"));
    }

    private PostDoc post(String visibility) { PostDoc p = new PostDoc(); p.setAuthorId("author"); p.setVisibility(visibility); return p; }
}
