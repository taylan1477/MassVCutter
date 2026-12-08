package io.github.taylan1477.trimdb.service;

/**
 * Computes community gamification score and rank titles from recipe and telemetry stats.
 */
public final class RankCalculator {

    private RankCalculator() {}

    public static long computeScore(long recipeCount, long totalDownloads, long videosTrimmed, double secondsSaved) {
        long safeRecipes = Math.max(0L, recipeCount);
        long safeDownloads = Math.max(0L, totalDownloads);
        long safeVideos = Math.max(0L, videosTrimmed);
        long safeMinutes = Math.max(0L, Math.round(secondsSaved / 60.0));
        return (safeRecipes * 50L) + (safeDownloads * 10L) + (safeVideos * 2L) + safeMinutes;
    }

    public static String determineRank(long score) {
        if (score >= 5000) return "TrimDB Legend";
        if (score >= 1500) return "Archive Master";
        if (score >= 500) return "Series Curator";
        if (score >= 100) return "Episode Hunter";
        return "Novice Cutter";
    }
}
