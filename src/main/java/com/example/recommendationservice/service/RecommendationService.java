package com.example.recommendationservice.service;

import com.example.recommendationservice.dto.PostSummaryDto;
import com.example.recommendationservice.dto.RecommendationResponse;
import com.example.recommendationservice.model.PostDoc;
import com.example.recommendationservice.model.UserProfile;
import com.example.recommendationservice.repository.UserProfileRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;

/**
 * AI-powered recommendation engine that combines all recommendation signals
 * and generates natural-language explanations for each recommendation.
 *
 * <p>Signal sources:
 * <ol>
 *   <li>Content-based (kNN on post embeddings)</li>
 *   <li>Collaborative filtering (similar users' liked posts)</li>
 *   <li>Social signals (following graph)</li>
 *   <li>Trending (global engagement)</li>
 *   <li>Freshness (recency decay)</li>
 * </ol>
 *
 * <p>After merging signals, the service asks an LLM to explain why each
 * recommended post was selected, producing a user-friendly rationale.</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class RecommendationService {

    private final ContentBasedService contentBasedService;
    private final CollaborativeFilteringService collaborativeFilteringService;
    private final SocialSignalService socialSignalService;
    private final TrendingService trendingService;
    private final ScoringService scoringService;
    private final PostVisibilityPolicy visibilityPolicy;
    private final UserProfileRepository userProfileRepository;
    private final ChatClient.Builder chatClientBuilder;

    @Value("${recommendation.recommendation.limit:10}")
    private int defaultLimit;

    @Value("${recommendation.recommendation.max-candidates:50}")
    private int maxCandidates;

    @Value("${recommendation.recommendation.explain:true}")
    private boolean explainEnabled;

    /**
     * Get AI-powered recommendations for a user.
     *
     * @param userId the user to generate recommendations for
     * @param limit number of recommendations to return
     * @param excludePostIds posts to exclude (e.g. already seen)
     * @return recommendations with AI-generated explanations
     */
    public RecommendationResponse getRecommendations(String userId, int limit, Set<String> excludePostIds) {
        if (limit <= 0) limit = defaultLimit;
        if (excludePostIds == null) excludePostIds = Collections.emptySet();

        log.info("Generating AI recommendations for user={}, limit={}, excludes={}", userId, limit, excludePostIds.size());

        // 1. Gather candidate posts from all signal sources
        Set<String> seen = new HashSet<>(excludePostIds);
        List<PostDoc> contentRecs = contentBasedService.getContentBasedPosts(userId, maxCandidates, seen);
        seen.addAll(contentRecs.stream().map(PostDoc::getId).collect(Collectors.toSet()));

        List<PostDoc> collabRecs = collaborativeFilteringService.getCollaborativePosts(userId, maxCandidates, seen);
        seen.addAll(collabRecs.stream().map(PostDoc::getId).collect(Collectors.toSet()));

        List<PostDoc> socialRecs = socialSignalService.getPostsFromFollowing(userId, maxCandidates, seen);
        seen.addAll(socialRecs.stream().map(PostDoc::getId).collect(Collectors.toSet()));

        List<PostDoc> trendingRecs = trendingService.getTrendingPosts(maxCandidates);
        seen.addAll(trendingRecs.stream().map(PostDoc::getId).collect(Collectors.toSet()));

        // 2. Merge all candidates with dedup and scoring
        Map<String, PostDoc> candidateMap = new LinkedHashMap<>();
        contentRecs.forEach(p -> candidateMap.putIfAbsent(p.getId(), p));
        collabRecs.forEach(p -> candidateMap.putIfAbsent(p.getId(), p));
        socialRecs.forEach(p -> candidateMap.putIfAbsent(p.getId(), p));
        trendingRecs.forEach(p -> candidateMap.putIfAbsent(p.getId(), p));

        List<PostDoc> candidates = new ArrayList<>(candidateMap.values());
        candidates = visibilityPolicy.visibleTo(candidates, userId);

        // 3. Score each candidate
        Set<String> following = userProfileRepository.findById(userId)
                .map(UserProfile::getFollowingIds)
                .filter(Objects::nonNull)
                .map(HashSet::new)
                .orElseGet(HashSet::new);
        List<RecommendationResponse.ScoredPost> scored = candidates.stream()
                .map(post -> {
                    double score = computeRecommendationScore(post, userId, following, seen);
                    return RecommendationResponse.ScoredPost.builder()
                            .post(post)
                            .score(score)
                            .build();
                })
                .sorted(Comparator.comparingDouble(RecommendationResponse.ScoredPost::getScore).reversed())
                .limit(limit)
                .collect(Collectors.toList());

        // 4. Generate AI explanations
        String userContext = buildUserContext(userId);
        String explanations = explainEnabled ? generateExplanations(scored, userContext) : null;

        // 5. Build response
        List<PostSummaryDto> postDtos = scored.stream()
                .map(sp -> {
                    PostDoc p = sp.getPost();
                    return PostSummaryDto.builder()
                            .postId(p.getId())
                            .authorId(p.getAuthorId())
                            .authorDisplayName(p.getAuthorDisplayName())
                            .authorAvatarUrl(p.getAuthorAvatarUrl())
                            .text(p.getText())
                            .postType(p.getPostType())
                            .category(p.getCategory())
                            .tags(p.getTags())
                            .mediaUrls(p.getMediaUrls())
                            .relatedTrainingId(p.getRelatedTrainingId())
                            .durationMinutes(p.getDurationMinutes())
                            .caloriesBurned(p.getCaloriesBurned())
                            .likesCount(p.getLikesCount())
                            .commentsCount(p.getCommentsCount())
                            .sharesCount(p.getSharesCount())
                            .savesCount(p.getSavesCount())
                            .score(sp.getScore())
                            .createdAt(p.getCreatedAt())
                            .build();
                })
                .collect(Collectors.toList());

        return RecommendationResponse.builder()
                .posts(postDtos)
                .explanations(explanations)
                .signalBreakdown(buildSignalBreakdown(contentRecs, collabRecs, socialRecs, trendingRecs))
                .build();
    }

    // -------------------------------------------------------------------------
    // Private helpers
    // -------------------------------------------------------------------------

    private double computeRecommendationScore(PostDoc post, String userId,
                                               Set<String> following, Set<String> seen) {
        // Base engagement score
        double engagement = scoringService.calculateEngagementScore(
                post.getLikesCount(), post.getCommentsCount(),
                post.getSavesCount(), post.getSharesCount());

        // Social signal
        double social = following.contains(post.getAuthorId()) ? 1.0 : 0.0;

        // Freshness
        double freshness = scoringService.freshnessScore(post.getCreatedAt());

        // Deduct if already seen
        double seenPenalty = seen.contains(post.getId()) ? 0.3 : 0.0;

        return engagement * 0.35 + social * 0.25 + freshness * 0.20 + (1.0 - seenPenalty) * 0.20;
    }

    private String buildUserContext(String userId) {
        try {
            Optional<UserProfile> profile = userProfileRepository.findById(userId);
            if (profile.isPresent()) {
                UserProfile p = profile.get();
                return String.format("User %s has liked %d posts, saved %d posts, viewed %d posts.",
                        userId,
                        p.getLikedPostIds() != null ? p.getLikedPostIds().size() : 0,
                        p.getSavedPostIds() != null ? p.getSavedPostIds().size() : 0,
                        p.getViewedPostIds() != null ? p.getViewedPostIds().size() : 0);
            }
        } catch (Exception e) {
            log.warn("Failed to build user context for {}: {}", userId, e.getMessage());
        }
        return "User " + userId + " (no profile data available).";
    }

    private String generateExplanations(List<RecommendationResponse.ScoredPost> scoredPosts, String userContext) {
        try {
            if (scoredPosts.isEmpty()) return null;

            String postContext = scoredPosts.stream()
                    .limit(5) // limit to avoid prompt overflow
                    .map(sp -> String.format("- [%s] \"%s\" by %s | likes=%d | score=%.2f",
                            sp.getPost().getPostType(),
                            sp.getPost().getText() != null ? sp.getPost().getText().substring(0, Math.min(sp.getPost().getText().length(), 100)) : "",
                            sp.getPost().getAuthorDisplayName() != null ? sp.getPost().getAuthorDisplayName() : sp.getPost().getAuthorId(),
                            sp.getPost().getLikesCount(),
                            sp.getScore()))
                    .collect(Collectors.joining("\n"));

            String systemPrompt = """
                    You are a fitness social feed assistant. Explain why specific posts are being recommended to the user.
                    Be friendly, motivational, and concise (2-3 sentences per post).
                    Reference the user's interests when possible.
                    If a post is trending, mention that. If it's from someone they follow, mention that too.
                    """;

            String userPrompt = String.format("""
                    %s

                    Recommended posts:
                    %s

                    For each post, briefly explain why it was recommended.
                    Format: Post 1: <explanation>
                            Post 2: <explanation>
                            ...
                    """, userContext, postContext);

            return chatClientBuilder.build()
                    .prompt()
                    .system(systemPrompt)
                    .user(userPrompt)
                    .call()
                    .content();
        } catch (Exception e) {
            log.warn("Failed to generate AI explanations: {}", e.getMessage());
            return null;
        }
    }

    private Map<String, Integer> buildSignalBreakdown(List<PostDoc> contentRecs,
                                                       List<PostDoc> collabRecs,
                                                       List<PostDoc> socialRecs,
                                                       List<PostDoc> trendingRecs) {
        Map<String, Integer> breakdown = new LinkedHashMap<>();
        breakdown.put("content-based", contentRecs.size());
        breakdown.put("collaborative", collabRecs.size());
        breakdown.put("social", socialRecs.size());
        breakdown.put("trending", trendingRecs.size());
        return breakdown;
    }
}
