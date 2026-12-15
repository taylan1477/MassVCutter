package io.github.taylan1477.massvideocutter.core.trimdb;

import java.util.Locale;
import java.util.Optional;

/**
 * Pure helper utilities for TrimDB rank tiers, progress ratios, circular avatar initials,
 * duration formatting, and client-side profile edit validation.
 */
public final class RankProgressHelper {

    public record RankProgress(
            String currentRank,
            String nextRank,
            long currentScore,
            long tierFloor,
            long nextThreshold,
            double progressRatio,
            String accentHex
    ) {}

    private RankProgressHelper() {}

    /**
     * Computes rank title, next tier target, badge color, and normalized {@code [0.0, 1.0]}
     * progress bar ratio matching {@code RankCalculator} on {@code trimdb-server}.
     */
    public static RankProgress computeProgress(long score) {
        long safeScore = Math.max(0L, score);
        if (safeScore >= 5000L) {
            return new RankProgress("TrimDB Legend", null, safeScore, 5000L, 5000L, 1.0, "#FFD700");
        }
        if (safeScore >= 1500L) {
            return new RankProgress("Archive Master", "TrimDB Legend", safeScore, 1500L, 5000L,
                    ratio(safeScore, 1500L, 5000L), "#FFA726");
        }
        if (safeScore >= 500L) {
            return new RankProgress("Series Curator", "Archive Master", safeScore, 500L, 1500L,
                    ratio(safeScore, 500L, 1500L), "#AB47BC");
        }
        if (safeScore >= 100L) {
            return new RankProgress("Episode Hunter", "Series Curator", safeScore, 100L, 500L,
                    ratio(safeScore, 100L, 500L), "#4FC3F7");
        }
        return new RankProgress("Novice Cutter", "Episode Hunter", safeScore, 0L, 100L,
                ratio(safeScore, 0L, 100L), "#9E9E9E");
    }

    private static double ratio(long score, long floor, long ceiling) {
        if (ceiling <= floor) {
            return 1.0;
        }
        return Math.max(0.0, Math.min(1.0, (double) (score - floor) / (double) (ceiling - floor)));
    }

    /**
     * Generates 1–2 uppercase initials for circular avatar fallback badges.
     */
    public static String computeInitials(String displayName) {
        if (displayName == null) {
            return "?";
        }
        String trimmed = displayName.trim();
        if (trimmed.isEmpty()) {
            return "?";
        }
        Locale tr = Locale.forLanguageTag("tr");
        String[] words = trimmed.split("\\s+");
        if (words.length >= 2) {
            String first = words[0].substring(0, 1).toUpperCase(tr);
            String last = words[words.length - 1].substring(0, 1).toUpperCase(tr);
            return first + last;
        }
        String single = words[0];
        if (single.length() >= 2) {
            return single.substring(0, 2).toUpperCase(tr);
        }
        return single.toUpperCase(tr);
    }

    /**
     * Formats seconds saved into compact human-readable units.
     */
    public static String formatSavedDuration(double seconds) {
        if (!Double.isFinite(seconds) || seconds <= 0.0) {
            return "0s";
        }
        if (seconds < 60.0) {
            return Math.round(seconds) + "s";
        }
        if (seconds < 3600.0) {
            return String.format(Locale.US, "%.1f min", seconds / 60.0);
        }
        return String.format(Locale.US, "%.1f hrs", seconds / 3600.0);
    }

    /**
     * Validates profile edit inputs against backend {@code UpdateProfileRequest} constraints.
     *
     * @return empty if valid, or a user-facing validation error message.
     */
    public static Optional<String> validateProfileEdit(
            String displayName,
            String bio,
            String avatarUrl,
            String customTitle) {
        String name = displayName != null ? displayName.trim() : "";
        if (name.isEmpty()) {
            return Optional.of("Display name is required.");
        }
        if (name.length() > 150) {
            return Optional.of("Display name must be 150 characters or less.");
        }
        if (bio != null && bio.trim().length() > 500) {
            return Optional.of("Bio must be 500 characters or less.");
        }
        if (customTitle != null && customTitle.trim().length() > 80) {
            return Optional.of("Custom title must be 80 characters or less.");
        }
        if (avatarUrl != null && !avatarUrl.trim().isEmpty()) {
            String url = avatarUrl.trim();
            if (url.length() > 512) {
                return Optional.of("Avatar URL must be 512 characters or less.");
            }
            if (!isAllowedAvatarReference(url)) {
                return Optional.of("Custom image URLs are disabled; upload a local avatar image instead.");
            }
        }
        return Optional.empty();
    }

    public static boolean isAllowedAvatarReference(String url) {
        if (url == null || url.isBlank()) {
            return true;
        }
        String trimmed = url.trim();
        return trimmed.matches("^/api/users/\\d+/avatar(\\?.*)?$")
                || trimmed.startsWith("https://lh3.googleusercontent.com/");
    }
}
