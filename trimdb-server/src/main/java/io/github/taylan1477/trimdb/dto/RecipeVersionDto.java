package io.github.taylan1477.trimdb.dto;

import java.time.LocalDateTime;

public record RecipeVersionDto(
        Long id,
        Long recipeId,
        int versionNumber,
        String series,
        String description,
        int episodeCount,
        String changeNote,
        Long editedByUserId,
        LocalDateTime createdAt
) {}
