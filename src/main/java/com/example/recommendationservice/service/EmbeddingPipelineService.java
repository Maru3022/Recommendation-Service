package com.example.recommendationservice.service;

import com.example.recommendationservice.model.PostDoc;
import com.example.recommendationservice.repository.PostSearchRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.elasticsearch.client.elc.ElasticsearchTemplate;
import org.springframework.data.elasticsearch.core.IndexOperations;
import org.springframework.data.elasticsearch.core.document.Document;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Full embedding pipeline for data ingestion.
 *
 * <p>Handles the complete flow:
 * <ol>
 *   <li>Build text representation from post fields</li>
 *   <li>Generate embedding via Spring AI EmbeddingModel (OpenAI or local fallback)</li>
 *   <li>Store post document with embedding in Elasticsearch</li>
 *   <li>Ensure ES index mapping includes dense_vector field</li>
 * </ol>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class EmbeddingPipelineService {

    private final EmbeddingModel embeddingModel;
    private final PostSearchRepository postSearchRepository;
    private final ElasticsearchTemplate elasticsearchTemplate;

    @Value("${fitflow.embeddings.enabled:true}")
    private boolean embeddingsEnabled;

    @Value("${fitflow.embeddings.dims:1536}")
    private int embeddingDims;

    /**
     * Ingest a single post: build text, generate embedding, store in ES.
     * Returns the stored PostDoc with embedding populated.
     */
    @Transactional
    public PostDoc ingestPost(PostDoc post) {
        ensureIndexExists();

        if (post.getCreatedAt() == null) {
            post.setCreatedAt(java.time.Instant.now());
        }

        if (embeddingsEnabled) {
            Optional<float[]> embedding = generateEmbedding(post);
            embedding.ifPresent(post::setEmbedding);
        }

        PostDoc saved = postSearchRepository.save(post);
        log.info("Ingested post {} with embedding={}", saved.getId(), saved.getEmbedding() != null);
        return saved;
    }

    /**
     * Batch ingest multiple posts.
     */
    @Transactional
    public List<PostDoc> ingestPosts(List<PostDoc> posts) {
        if (posts == null || posts.isEmpty()) return List.of();

        ensureIndexExists();
        log.info("Batch ingesting {} posts (embeddings={})", posts.size(), embeddingsEnabled);

        List<PostDoc> enriched = posts.stream()
                .peek(post -> {
                    if (post.getCreatedAt() == null) {
                        post.setCreatedAt(java.time.Instant.now());
                    }
                    if (embeddingsEnabled) {
                        generateEmbedding(post).ifPresent(post::setEmbedding);
                    }
                })
                .collect(Collectors.toList());

        Iterable<PostDoc> savedIterable = postSearchRepository.saveAll(enriched);
        List<PostDoc> saved = new java.util.ArrayList<>();
        savedIterable.forEach(saved::add);
        log.info("Batch ingested {} posts", saved.size());
        return saved;
    }

    /**
     * Re-ingest a post: delete old, compute new embedding, store fresh.
     */
    @Transactional
    public PostDoc reIngestPost(String postId) {
        Optional<PostDoc> existing = postSearchRepository.findById(postId);
        if (existing.isEmpty()) {
            log.warn("Cannot re-ingest post {}: not found", postId);
            return null;
        }

        postSearchRepository.deleteById(postId);
        PostDoc post = existing.get();
        log.info("Re-ingesting post {}", postId);
        return ingestPost(post);
    }

    // -------------------------------------------------------------------------
    // Private helpers
    // -------------------------------------------------------------------------

    private Optional<float[]> generateEmbedding(PostDoc post) {
        try {
            String tagsStr = post.getTags() != null
                    ? post.getTags().stream().collect(Collectors.joining(" "))
                    : "";
            String text = String.format("Post type: %s. Category: %s. Tags: %s. Text: %s",
                    post.getPostType() != null ? post.getPostType() : "",
                    post.getCategory() != null ? post.getCategory() : "",
                    tagsStr,
                    post.getText() != null ? post.getText() : "");

            float[] embedding = embeddingModel.embed(text);
            log.debug("Generated embedding for post {}: dim={}", post.getId(), embedding.length);
            return Optional.of(embedding);
        } catch (Exception e) {
            log.error("Failed to generate embedding for post {}: {}", post.getId(), e.getMessage());
            return Optional.empty();
        }
    }

    private void ensureIndexExists() {
        try {
            IndexOperations indexOps = elasticsearchTemplate.indexOps(PostDoc.class);
            if (!indexOps.exists()) {
                log.info("Creating Elasticsearch index 'posts' with embedding mapping");
                indexOps.create();

                // Ensure the embedding field has the correct dense_vector mapping
                Document mapping = Document.create();
                mapping.put("properties", Map.of(
                        "embedding", Map.of(
                                "type", "dense_vector",
                                "dims", embeddingDims,
                                "similarity", "cosine"
                        )
                ));
                indexOps.putMapping(mapping);
                log.info("Elasticsearch index mapping configured (dims={}, sim=cosine)", embeddingDims);
            }
        } catch (Exception e) {
            log.warn("Failed to ensure index exists: {}", e.getMessage());
        }
    }
}
