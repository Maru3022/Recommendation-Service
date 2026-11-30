package com.example.recommendationservice.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingRequest;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.ai.document.Document;
import org.springframework.ai.transformer.splitter.TextSplitter;
import org.springframework.ai.vectorstore.SimpleVectorStore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Provides a lightweight local embedding fallback when no OpenAI API key is configured.
 *
 * <p>Uses a hash-based feature vector approach (SimHash-style) to generate
 * deterministic 1536-dimensional vectors from text content. This allows the
 * full embedding pipeline to work in local/dev/test environments without
 * any external API dependency.</p>
 */
@Configuration
@Slf4j
public class LocalEmbeddingConfig {

    private static final int EMBEDDING_DIM = 1536;

    @Value("${spring.ai.openai.api-key:}")
    private String openAiApiKey;

    @Bean
    @ConditionalOnProperty(name = "spring.ai.openai.api-key", havingValue = "", matchIfMissing = true)
    @ConditionalOnMissingBean(EmbeddingModel.class)
    public EmbeddingModel localEmbeddingModel() {
        log.info("No OpenAI API key configured — using local hash-based embedding fallback (dim={})", EMBEDDING_DIM);
        return new LocalEmbeddingModel();
    }

    /**
     * SimHash-style embedding model that produces deterministic 1536-dim vectors.
     * Uses character n-gram hashing for feature extraction.
     */
    static class LocalEmbeddingModel implements EmbeddingModel {

        private final Map<String, float[]> cache = new ConcurrentHashMap<>();

        @Override
        public EmbeddingResponse call(EmbeddingRequest request) {
            List<String> inputs = request.getInstructions();
            List<Embedding> embeddings = new ArrayList<>(inputs.size());
            for (int i = 0; i < inputs.size(); i++) {
                embeddings.add(new Embedding(embed(inputs.get(i)), i));
            }
            return new EmbeddingResponse(embeddings);
        }

        @Override
        public float[] embed(Document document) {
            return document == null ? new float[EMBEDDING_DIM] : embed(document.getText());
        }

        @Override
        public float[] embed(String text) {
            if (text == null || text.isBlank()) {
                return new float[EMBEDDING_DIM];
            }
            return cache.computeIfAbsent(text, this::computeHashEmbedding);
        }

        private float[] computeHashEmbedding(String text) {
            float[] vector = new float[EMBEDDING_DIM];

            // Extract character n-grams (2, 3, 4) for richer feature space
            String lower = text.toLowerCase(java.util.Locale.ROOT);
            for (int n = 2; n <= 4; n++) {
                for (int i = 0; i <= lower.length() - n; i++) {
                    String ngram = lower.substring(i, i + n);
                    int hash = hash(ngram);
                    int dim = Math.floorMod(hash, EMBEDDING_DIM);
                    // Use sign of hash to determine +1 or -1
                    vector[dim] += (hash > 0) ? 1.0f : -1.0f;
                }
            }

            // Normalize to unit vector
            double norm = 0;
            for (float v : vector) norm += v * v;
            norm = Math.sqrt(norm);
            if (norm > 0) {
                for (int i = 0; i < EMBEDDING_DIM; i++) {
                    vector[i] /= norm;
                }
            }

            return vector;
        }

        private int hash(String s) {
            try {
                MessageDigest md = MessageDigest.getInstance("MD5");
                byte[] digest = md.digest(s.getBytes(StandardCharsets.UTF_8));
                return (digest[0] & 0xFF) | ((digest[1] & 0xFF) << 8)
                        | ((digest[2] & 0xFF) << 16) | ((digest[3] & 0xFF) << 24);
            } catch (Exception e) {
                return s.hashCode();
            }
        }
    }
}
