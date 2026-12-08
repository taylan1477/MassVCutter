package io.github.taylan1477.trimdb.dto;

public record RecipeSummaryDto(
        Long id,
        String series,
        String description,
        int version,
        int episodeCount,
        int downloadCount,
        double averageRating,
        int ratingCount
) {}
