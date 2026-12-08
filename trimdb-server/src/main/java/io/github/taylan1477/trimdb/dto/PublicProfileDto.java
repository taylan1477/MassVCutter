package io.github.taylan1477.trimdb.dto;

import java.util.List;

public record PublicProfileDto(
        Long id,
        String displayName,
        String avatarUrl,
        String bio,
        String rank,
        String customTitle,
        long score,
        long recipeCount,
        long totalDownloads,
        long totalVideosTrimmed,
        double totalSecondsSaved,
        List<RecipeSummaryDto> recipes
) {}
