package com.example.recommendationservice.service;

import com.example.recommendationservice.config.FeedProperties;
import com.example.recommendationservice.dto.FeedRequest;
import com.example.recommendationservice.dto.FeedResponse;
import com.example.recommendationservice.dto.PostSummaryDto;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class FeedService {

    private static final String FEED_CACHE_PREFIX = "feed:";
    private static final long FEED_TTL_MINUTES = 10;

    private final FeedScoringService feedScoringService;
    private final FeedProperties feedProperties;
    private final RedisTemplate<String, Object> redisTemplate;
    private final ObjectMapper objectMapper;

    public FeedResponse getFeed(FeedRequest request) {
        String cacheKey = buildCacheKey(request);
        List<PostSummaryDto> all = tryGetFromCache(cacheKey);

        if (all == null) {
            int candidateCount = Math.min(
                    request.getSize() * feedProperties.getCandidateMultiplier(),
                    feedProperties.getMaxCandidates()
            );

            all = feedScoringService.buildFeed(
                    request.getUserId(),
                    candidateCount,
                    request.getExcludePostIds()
            );
            tryPutToCache(cacheKey, all);
        }

        return buildPageResponse(all, request);
    }

    private String buildCacheKey(FeedRequest request) {
        String exclusions = request.getExcludePostIds() == null
                ? ""
                : request.getExcludePostIds().stream()
                        .sorted()
                        .collect(Collectors.joining("\n"));
        return FEED_CACHE_PREFIX + request.getUserId()
                + ":size:" + request.getSize()
                + ":exclude:" + sha256(exclusions);
    }

    private String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    private FeedResponse buildPageResponse(List<PostSummaryDto> all, FeedRequest request) {
        long requestedFrom = (long) request.getPage() * request.getSize();
        int from = (int) Math.min(requestedFrom, all.size());
        int to = Math.min(from + request.getSize(), all.size());
        List<PostSummaryDto> page = from >= all.size() ? List.of() : all.subList(from, to);

        return FeedResponse.builder()
                .posts(page)
                .page(request.getPage())
                .size(page.size())
                .hasMore(to < all.size())
                .build();
    }

    public void invalidateCache(String userId) {
        try {
            String pattern = FEED_CACHE_PREFIX + userId + ":*";
            org.springframework.data.redis.core.Cursor<String> cursor = redisTemplate.scan(
                    org.springframework.data.redis.core.ScanOptions.scanOptions()
                            .match(pattern)
                            .count(100)
                            .build()
            );

            List<String> keysToDelete = new java.util.ArrayList<>();
            while (cursor.hasNext()) {
                keysToDelete.add(cursor.next());
                if (keysToDelete.size() >= 1000) {
                    redisTemplate.delete(keysToDelete);
                    keysToDelete.clear();
                }
            }
            cursor.close();

            if (!keysToDelete.isEmpty()) {
                redisTemplate.delete(keysToDelete);
                log.debug("Invalidated {} feed cache keys", keysToDelete.size());
            }
        } catch (Exception e) {
            log.warn("Failed to invalidate feed cache (errorType={})",
                    e.getClass().getSimpleName());
        }
    }

    private List<PostSummaryDto> tryGetFromCache(String cacheKey) {
        try {
            Object raw = redisTemplate.opsForValue().get(cacheKey);
            if (raw == null) {
                return null;
            }
            String json = raw instanceof String s ? s : objectMapper.writeValueAsString(raw);
            return objectMapper.readValue(json, new TypeReference<List<PostSummaryDto>>() {});
        } catch (Exception e) {
            log.warn("Feed cache read failed (errorType={})",
                    e.getClass().getSimpleName());
            return null;
        }
    }

    private void tryPutToCache(String cacheKey, List<PostSummaryDto> posts) {
        try {
            String json = objectMapper.writeValueAsString(posts);
            redisTemplate.opsForValue().set(cacheKey, json, FEED_TTL_MINUTES, TimeUnit.MINUTES);
        } catch (Exception e) {
            log.warn("Feed cache write failed (errorType={})",
                    e.getClass().getSimpleName());
        }
    }
}