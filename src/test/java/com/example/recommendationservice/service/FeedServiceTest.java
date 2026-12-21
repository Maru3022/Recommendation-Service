package com.example.recommendationservice.service;

import com.example.recommendationservice.config.FeedProperties;
import com.example.recommendationservice.dto.FeedRequest;
import com.example.recommendationservice.dto.FeedResponse;
import com.example.recommendationservice.dto.PostSummaryDto;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class FeedServiceTest {

    @Mock private FeedScoringService feedScoringService;
    @Mock private FeedProperties feedProperties;
    @Mock private RedisTemplate<String, Object> redisTemplate;
    @Mock private ValueOperations<String, Object> valueOperations;
    @Mock private ObjectMapper objectMapper;
    @Mock private Cursor<String> cursor;

    @InjectMocks
    private FeedService feedService;

    private FeedRequest feedRequest;

    @BeforeEach
    void setUp() throws Exception {
        feedRequest = new FeedRequest();
        feedRequest.setUserId("user1");
        feedRequest.setPage(0);
        feedRequest.setSize(2);
        feedRequest.setExcludePostIds(Set.of());

        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        when(feedProperties.getCandidateMultiplier()).thenReturn(3);
        when(feedProperties.getMaxCandidates()).thenReturn(300);
        when(objectMapper.writeValueAsString(any())).thenReturn("[{}]");
    }

    @Test
    void getFeed_returnsOnlyRequestedPageFromCache() throws Exception {
        List<PostSummaryDto> posts = createPosts(5);
        when(valueOperations.get(anyString())).thenReturn("[cached]");
        when(objectMapper.readValue(eq("[cached]"), any(TypeReference.class))).thenReturn(posts);
        feedRequest.setPage(1);

        FeedResponse result = feedService.getFeed(feedRequest);

        assertThat(result.getPosts()).extracting(PostSummaryDto::getPostId)
                .containsExactly("post3", "post4");
        assertThat(result.getPage()).isEqualTo(1);
        assertThat(result.getSize()).isEqualTo(2);
        assertThat(result.isHasMore()).isTrue();
        verify(feedScoringService, never()).buildFeed(any(), anyInt(), anySet());
    }

    @Test
    void getFeed_buildsAndCachesCandidateListOnCacheMiss() {
        List<PostSummaryDto> posts = createPosts(5);
        when(valueOperations.get(anyString())).thenReturn(null);
        when(feedScoringService.buildFeed("user1", 6, Set.of())).thenReturn(posts);

        FeedResponse result = feedService.getFeed(feedRequest);

        assertThat(result.getPosts()).extracting(PostSummaryDto::getPostId)
                .containsExactly("post1", "post2");
        assertThat(result.isHasMore()).isTrue();
        verify(feedScoringService).buildFeed("user1", 6, Set.of());
        verify(valueOperations).set(anyString(), anyString(), eq(10L), any());
    }

    @Test
    void getFeed_returnsEmptyPageWhenOffsetExceedsCandidates() throws Exception {
        List<PostSummaryDto> posts = createPosts(3);
        when(valueOperations.get(anyString())).thenReturn("[cached]");
        when(objectMapper.readValue(eq("[cached]"), any(TypeReference.class))).thenReturn(posts);
        feedRequest.setPage(Integer.MAX_VALUE);

        FeedResponse result = feedService.getFeed(feedRequest);

        assertThat(result.getPosts()).isEmpty();
        assertThat(result.isHasMore()).isFalse();
    }

    @Test
    void getFeed_usesDifferentCacheKeyForDifferentExclusions() {
        when(valueOperations.get(anyString())).thenReturn(null);
        when(feedScoringService.buildFeed(anyString(), anyInt(), anySet())).thenReturn(List.of());

        feedService.getFeed(feedRequest);
        feedRequest.setExcludePostIds(Set.of("excluded-post"));
        feedService.getFeed(feedRequest);

        verify(valueOperations, times(2)).get(anyString());
        verify(feedScoringService, times(2)).buildFeed(anyString(), anyInt(), anySet());
    }

    @Test
    void getFeed_usesDifferentCacheKeyForDifferentPageSizes() {
        when(valueOperations.get(anyString())).thenReturn(null);
        when(feedScoringService.buildFeed(anyString(), anyInt(), anySet())).thenReturn(List.of());

        feedService.getFeed(feedRequest);
        feedRequest.setSize(3);
        feedService.getFeed(feedRequest);

        verify(valueOperations, times(2)).get(anyString());
    }

    @Test
    void getFeed_respectsMaxCandidatesLimit() {
        feedRequest.setSize(50);
        when(valueOperations.get(anyString())).thenReturn(null);
        when(feedProperties.getMaxCandidates()).thenReturn(100);
        when(feedScoringService.buildFeed("user1", 100, Set.of())).thenReturn(List.of());

        feedService.getFeed(feedRequest);

        verify(feedScoringService).buildFeed("user1", 100, Set.of());
    }

    @Test
    void invalidateCache_deletesUserCacheKeys() {
        when(redisTemplate.scan(any())).thenReturn(cursor);
        when(cursor.hasNext()).thenReturn(true, true, false);
        when(cursor.next()).thenReturn("feed:user1:size:2:exclude:a", "feed:user1:size:3:exclude:b");

        feedService.invalidateCache("user1");

        verify(redisTemplate).delete(List.of(
                "feed:user1:size:2:exclude:a",
                "feed:user1:size:3:exclude:b"
        ));
    }

    @Test
    void invalidateCache_handlesNoKeys() {
        when(redisTemplate.scan(any())).thenReturn(cursor);
        when(cursor.hasNext()).thenReturn(false);

        feedService.invalidateCache("user1");

        verify(redisTemplate, never()).delete(any(Collection.class));
    }

    @Test
    void invalidateCache_handlesException() {
        when(redisTemplate.scan(any())).thenThrow(new RuntimeException("Redis error"));

        feedService.invalidateCache("user1");
    }

    private List<PostSummaryDto> createPosts(int count) {
        return java.util.stream.IntStream.rangeClosed(1, count)
                .mapToObj(index -> {
                    PostSummaryDto dto = new PostSummaryDto();
                    dto.setPostId("post" + index);
                    dto.setAuthorId("author" + index);
                    dto.setText("Post " + index);
                    dto.setScore(0.8);
                    dto.setCreatedAt(Instant.now());
                    return dto;
                })
                .toList();
    }
}