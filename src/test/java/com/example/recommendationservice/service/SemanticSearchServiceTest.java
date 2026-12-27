package com.example.recommendationservice.service;

import com.example.recommendationservice.model.PostDoc;
import com.example.recommendationservice.model.SearchResponse;
import com.example.recommendationservice.repository.PostSearchRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.SearchHit;
import org.springframework.data.elasticsearch.core.SearchHits;
import org.springframework.data.elasticsearch.core.query.Query;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class SemanticSearchServiceTest {

    @Mock private EmbeddingService embeddingService;
    @Mock private ElasticsearchOperations elasticsearchOperations;
    @Mock private PostSearchRepository postSearchRepository;
    @Mock private ChatClient.Builder chatClientBuilder;
    @Mock private ChatClient chatClient;
    @Mock private ChatClient.ChatClientRequestSpec requestSpec;
    @Mock private ChatClient.CallResponseSpec callResponseSpec;
    @Mock private PostVisibilityPolicy visibilityPolicy;

    @InjectMocks
    private SemanticSearchService semanticSearchService;

    private PostDoc testPost;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(semanticSearchService, "externalProcessingEnabled", true);
        testPost = new PostDoc();
        testPost.setId("post1");
        testPost.setAuthorId("author1");
        testPost.setText("Test post about fitness");
        testPost.setCreatedAt(Instant.now());
        testPost.setVisibility("PUBLIC");
        when(visibilityPolicy.visibleTo(anyList(), anyString()))
                .thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void externalProcessingDisabled_keepsQueryAndPostDataInsideFitFlow() {
        ReflectionTestUtils.setField(semanticSearchService, "externalProcessingEnabled", false);
        SearchHits<PostDoc> searchHits = searchHitsFor(testPost);
        when(elasticsearchOperations.search(any(Query.class), eq(PostDoc.class)))
                .thenReturn(searchHits);

        SearchResponse result = semanticSearchService.searchByQuery(
                "a sensitive query about my health", "user1", 10);

        assertThat(result.getPosts()).containsExactly(testPost);
        assertThat(result.getAiExplanation()).contains("local text search");
        verifyNoInteractions(embeddingService, chatClientBuilder);
        verify(elasticsearchOperations).search(any(Query.class), eq(PostDoc.class));
    }

    @SuppressWarnings("unchecked")
    private SearchHits<PostDoc> searchHitsFor(PostDoc post) {
        SearchHits<PostDoc> hits = mock(SearchHits.class);
        SearchHit<PostDoc> hit = mock(SearchHit.class);
        when(hit.getContent()).thenReturn(post);
        when(hits.getSearchHits()).thenReturn(List.of(hit));
        return hits;
    }

    @Test
    void searchByQuery_returnsSimilarPosts() {
        when(embeddingService.generateEmbeddingForQuery("fitness")).thenReturn(Optional.of(new float[1536]));

        @SuppressWarnings("unchecked")
        SearchHits<PostDoc> searchHits = mock(SearchHits.class);
        SearchHit<PostDoc> searchHit = mock(SearchHit.class);
        when(searchHit.getContent()).thenReturn(testPost);
        when(searchHits.getSearchHits()).thenReturn(List.of(searchHit));
        when(elasticsearchOperations.search(any(Query.class), eq(PostDoc.class))).thenReturn(searchHits);

        when(chatClientBuilder.build()).thenReturn(chatClient);
        when(chatClient.prompt()).thenReturn(requestSpec);
        when(requestSpec.system(anyString())).thenReturn(requestSpec);
        when(requestSpec.user(anyString())).thenReturn(requestSpec);
        when(requestSpec.call()).thenReturn(callResponseSpec);
        when(callResponseSpec.content()).thenReturn("These posts match your fitness query.");

        SearchResponse result = semanticSearchService.searchByQuery("fitness", "user1", 10);

        assertThat(result.getPosts()).hasSize(1);
        assertThat(result.getPosts().get(0).getId()).isEqualTo("post1");
        assertThat(result.getAiExplanation()).contains("fitness");
    }

    @Test
    void searchByQuery_doesNotSendPrivatePostContentToExternalAiExplanation() {
        testPost.setVisibility("PRIVATE");
        when(embeddingService.generateEmbeddingForQuery("private query"))
                .thenReturn(Optional.of(new float[1536]));

        @SuppressWarnings("unchecked")
        SearchHits<PostDoc> searchHits = mock(SearchHits.class);
        SearchHit<PostDoc> searchHit = mock(SearchHit.class);
        when(searchHit.getContent()).thenReturn(testPost);
        when(searchHits.getSearchHits()).thenReturn(List.of(searchHit));
        when(elasticsearchOperations.search(any(Query.class), eq(PostDoc.class))).thenReturn(searchHits);

        SearchResponse result = semanticSearchService.searchByQuery("private query", "author1", 10);

        assertThat(result.getPosts()).containsExactly(testPost);
        assertThat(result.getAiExplanation()).contains("No posts found");
        verifyNoInteractions(chatClientBuilder);
    }

    @Test
    void searchByQuery_doesNotSendFollowersOnlyPostContentToExternalAiExplanation() {
        testPost.setVisibility("FOLLOWERS_ONLY");
        when(embeddingService.generateEmbeddingForQuery("followers query"))
                .thenReturn(Optional.of(new float[1536]));

        @SuppressWarnings("unchecked")
        SearchHits<PostDoc> searchHits = mock(SearchHits.class);
        SearchHit<PostDoc> searchHit = mock(SearchHit.class);
        when(searchHit.getContent()).thenReturn(testPost);
        when(searchHits.getSearchHits()).thenReturn(List.of(searchHit));
        when(elasticsearchOperations.search(any(Query.class), eq(PostDoc.class))).thenReturn(searchHits);

        SearchResponse result = semanticSearchService.searchByQuery("followers query", "follower1", 10);

        assertThat(result.getPosts()).containsExactly(testPost);
        assertThat(result.getAiExplanation()).contains("No posts found");
        verifyNoInteractions(chatClientBuilder);
    }

    @Test
    void searchByQuery_fallsBackWhenEmbeddingFails() {
        when(embeddingService.generateEmbeddingForQuery("fitness")).thenReturn(Optional.empty());

        @SuppressWarnings("unchecked")
        SearchHits<PostDoc> searchHits = mock(SearchHits.class);
        SearchHit<PostDoc> searchHit = mock(SearchHit.class);
        when(searchHit.getContent()).thenReturn(testPost);
        when(searchHits.getSearchHits()).thenReturn(List.of(searchHit));
        when(elasticsearchOperations.search(any(Query.class), eq(PostDoc.class))).thenReturn(searchHits);

        SearchResponse result = semanticSearchService.searchByQuery("fitness", "user1", 10);

        assertThat(result.getPosts()).hasSize(1);
        assertThat(result.getAiExplanation()).isNotBlank();
    }

    @Test
    void searchByQuery_blankQueryFallsBackToRepository() {
        when(postSearchRepository.findAll(any(PageRequest.class))).thenReturn(new PageImpl<>(List.of(testPost)));

        SearchResponse result = semanticSearchService.searchByQuery("", "user1", 10);

        assertThat(result.getPosts()).hasSize(1);
    }
}
