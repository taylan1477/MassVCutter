package io.github.taylan1477.trimdb.dto;

import java.time.LocalDateTime;

public record CommentDto(
        Long id,
        Long recipeId,
        Long userId,
        String authorName,
        String body,
        LocalDateTime createdAt
) {}
