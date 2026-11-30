package com.example.recommendationservice.dto;

import com.example.recommendationservice.model.PostDoc;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;
import java.util.Map;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RecommendationResponse {

    private List<PostSummaryDto> posts;
    private String explanations;
    private Map<String, Integer> signalBreakdown;

    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class ScoredPost {
        private PostDoc post;
        private double score;
    }
}
