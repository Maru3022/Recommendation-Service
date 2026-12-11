package com.example.recommendationservice.service;

import com.example.recommendationservice.model.PostDoc;
import com.example.recommendationservice.model.SearchResponse;
import com.example.recommendationservice.repository.PostSearchRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.elasticsearch.client.elc.NativeQuery;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.elasticsearch.core.ElasticsearchOperations;
import org.springframework.data.elasticsearch.core.SearchHit;
import org.springframework.data.elasticsearch.core.SearchHits;
import org.springframework.data.elasticsearch.core.query.StringQuery;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.stream.Collectors;

/**
 * Semantic (RAG) search over the posts index.
 *
 * <ol>
 *   <li>Embed the user's free-text query via OpenAI</li>
 *   <li>Perform kNN search on {@code posts.embedding} in Elasticsearch</li>
 *   <li>Fall back to multi_match on text/tags/category if kNN returns nothing</li>
 *   <li>Ask GPT-4o-mini to explain why the results are relevant</li>
 * </ol>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class SemanticSearchService {

    private final EmbeddingService        embeddingService;
    private final ElasticsearchOperations elasticsearchOperations;
    private final PostVisibilityPolicy visibilityPolicy;
    private final PostSearchRepository    postSearchRepository;
    private final ChatClient.Builder      chatClientBuilder;

    @Value("${fitflow.ai.external-processing-enabled:false}")
    private boolean externalProcessingEnabled;

    // -------------------------------------------------------------------------

    public SearchResponse searchByQuery(String userQuery, String userId, int limit) {
        try {
            List<PostDoc> posts;
            if (externalProcessingEnabled) {
                float[] queryEmbedding = embeddingService.generateEmbeddingForQuery(userQuery).orElse(null);
                posts = queryEmbedding == null ? List.of() : performKnnSearch(queryEmbedding, limit);
                if (posts.isEmpty()) {
                    log.debug("External embedding unavailable or no kNN matches; using local text search");
                    posts = performFallbackSearch(userQuery, limit);
                }
            } else {
                // Privacy-by-default: the user's query remains inside FitFlow/Elasticsearch.
                posts = performFallbackSearch(userQuery, limit);
            }

            posts = visibilityPolicy.visibleTo(posts, userId);
            String explanation = externalProcessingEnabled
                    ? generateAiExplanation(userQuery, publicPostsOnly(posts))
                    : "AI processing is disabled; results were found using local text search.";

            return SearchResponse.builder()
                    .aiExplanation(explanation)
                    .posts(posts)
                    .build();
        } catch (Exception e) {
            log.warn("Semantic search failed; using local text search (errorType={})",
                    e.getClass().getSimpleName());
            List<PostDoc> posts = visibilityPolicy.visibleTo(
                    performFallbackSearch(userQuery, limit), userId);
            return SearchResponse.builder()
                    .aiExplanation("AI explanation is unavailable; showing local search results.")
                    .posts(posts)
                    .build();
        }
    }

    // -------------------------------------------------------------------------
    // Private helpers
    // -------------------------------------------------------------------------

    private List<PostDoc> publicPostsOnly(List<PostDoc> posts) {
        return posts.stream()
                .filter(post -> post.getVisibility() != null
                        && "PUBLIC".equalsIgnoreCase(post.getVisibility()))
                .toList();
    }

    private List<PostDoc> performKnnSearch(float[] queryEmbedding, int limit) {
        try {
            int numCandidates = Math.max(limit * 10, 50);

            // Build the float[] into a JSON array
            StringBuilder sb = new StringBuilder("[");
            for (int i = 0; i < queryEmbedding.length; i++) {
                if (i > 0) sb.append(",");
                sb.append(queryEmbedding[i]);
            }
            sb.append("]");

            String queryStr = String.format(
                    "{\"knn\":{\"field\":\"embedding\",\"query_vector\":%s,\"k\":%d,\"num_candidates\":%d},\"size\":%d}",
                    sb, limit, numCandidates, limit);

            StringQuery esQuery = new StringQuery(queryStr);
            SearchHits<PostDoc> hits = elasticsearchOperations.search(esQuery, PostDoc.class);

            List<PostDoc> posts = hits.getSearchHits().stream()
                    .map(SearchHit::getContent)
                    .collect(Collectors.toList());

            log.info("kNN search returned {} posts", posts.size());
            return posts;
        } catch (Exception e) {
            log.error("kNN search failed (errorType={})", e.getClass().getSimpleName());
            return List.of();
        }
    }

    private List<PostDoc> performFallbackSearch(String userQuery, int limit) {
        try {
            if (userQuery == null || userQuery.isBlank()) {
                return postSearchRepository.findAll(PageRequest.of(0, limit)).getContent();
            }
            NativeQuery query = NativeQuery.builder()
                    .withQuery(q -> q.multiMatch(m -> m
                            .query(userQuery)
                            .fields("text", "tags", "category", "postType")))
                    .withPageable(PageRequest.of(0, limit))
                    .build();
            SearchHits<PostDoc> hits = elasticsearchOperations.search(query, PostDoc.class);
            return hits.getSearchHits().stream()
                    .map(SearchHit::getContent)
                    .collect(Collectors.toList());
        } catch (Exception e) {
            log.error("Fallback search failed (errorType={})", e.getClass().getSimpleName());
            return List.of();
        }
    }

    private String generateAiExplanation(String userQuery, List<PostDoc> posts) {
        try {
            if (posts.isEmpty()) return "No posts found matching your query.";

            String postContext = posts.stream()
                    .map(p -> String.format("- [%s] by %s | tags: %s | text: %s",
                            p.getPostType(),
                            p.getAuthorId() != null ? p.getAuthorId() : "unknown",
                            p.getTags() != null ? String.join(", ", p.getTags()) : "",
                            p.getText() != null ? p.getText().substring(0, Math.min(p.getText().length(), 120)) : ""))
                    .collect(Collectors.joining("\n"));

            String systemPrompt = "You are a helpful fitness social feed assistant. Explain concisely why the provided posts are relevant to the user's query. Be friendly and motivational.";
            String userPrompt   = String.format("User query: %s\n\nPosts:\n%s\n\nWhy are these posts relevant?",
                    userQuery, postContext);

            return chatClientBuilder.build()
                    .prompt()
                    .system(systemPrompt)
                    .user(userPrompt)
                    .call()
                    .content();
        } catch (Exception e) {
            log.error("Failed to generate AI explanation (errorType={})",
                    e.getClass().getSimpleName());
            return "Showing posts relevant to your query.";
        }
    }
}
