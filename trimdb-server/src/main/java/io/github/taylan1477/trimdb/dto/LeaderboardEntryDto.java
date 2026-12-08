package io.github.taylan1477.trimdb.dto;

public record LeaderboardEntryDto(
        int position,
        Long userId,
        String displayName,
        String avatarUrl,
        String rank,
        long score,
        long primaryMetric,
        double secondaryMetric
) {}
