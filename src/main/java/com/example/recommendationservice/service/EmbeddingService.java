package com.example.recommendationservice.service;

import com.example.recommendationservice.model.PostDoc;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Generates 1536-dim OpenAI embeddings for posts and free-text queries.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class EmbeddingService {

    private final EmbeddingModel embeddingModel;

    @Value("${fitflow.ai.external-processing-enabled:false}")
    private boolean externalProcessingEnabled;

    /**
     * Build a text representation of the post and compute its embedding.
     * Combines text, tags, and category so kNN captures semantic intent.
     */
    public Optional<float[]> generateEmbeddingForPost(PostDoc post) {
        if (post == null || post.getVisibility() == null
                || !"PUBLIC".equalsIgnoreCase(post.getVisibility())) {
            log.debug("Skipping external embedding for non-public post");
            return Optional.empty();
        }
        try {
            String tagsStr = post.getTags() != null
                    ? post.getTags().stream().collect(Collectors.joining(" "))
                    : "";
            String text = String.format("Post type: %s. Category: %s. Tags: %s. Text: %s",
                    post.getPostType() != null ? post.getPostType() : "",
                    post.getCategory() != null ? post.getCategory() : "",
                    tagsStr,
                    post.getText() != null ? post.getText() : "");

            return embed(text, "post:" + post.getId());
        } catch (Exception e) {
            log.error("Failed to generate embedding for post: {}", post.getId(), e);
            return Optional.empty();
        }
    }

    /**
     * Compute an embedding for a free-text user query (semantic search).
     */
    public Optional<float[]> generateEmbeddingForQuery(String query) {
        return embed(query, "query");
    }

    // -------------------------------------------------------------------------

    private Optional<float[]> embed(String text, String label) {
        if (!externalProcessingEnabled) {
            log.debug("External AI processing is disabled; skipping {}", label);
            return Optional.empty();
        }
        try {
            EmbeddingResponse response = embeddingModel.embedForResponse(List.of(text));
            if (response != null && !response.getResults().isEmpty()) {
                float[] embedding = response.getResults().get(0).getOutput();
                log.debug("Generated embedding for {}", label);
                return Optional.of(embedding);
            }
            return Optional.empty();
        } catch (Exception e) {
            log.error("Failed to generate embedding (errorType={})", e.getClass().getSimpleName());
            return Optional.empty();
        }
    }
}
