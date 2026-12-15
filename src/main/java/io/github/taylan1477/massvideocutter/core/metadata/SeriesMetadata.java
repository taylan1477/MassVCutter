package io.github.taylan1477.massvideocutter.core.metadata;

/**
 * Immutable metadata record for an anime series retrieved from AniList or MyAnimeList.
 */
public record SeriesMetadata(
        String source,
        long externalId,
        String titleEnglish,
        String titleRomaji,
        Integer episodes,
        String description,
        String coverImageUrl,
        Long malId,
        Integer releaseYear,
        Integer popularity
) {
    /**
     * Backward-compatible 7-arg constructor deriving {@code malId} when {@code source} is {@code "mal"}.
     */
    public SeriesMetadata(
            String source,
            long externalId,
            String titleEnglish,
            String titleRomaji,
            Integer episodes,
            String description,
            String coverImageUrl) {
        this(source, externalId, titleEnglish, titleRomaji, episodes, description, coverImageUrl,
                "mal".equalsIgnoreCase(source) && externalId > 0 ? externalId : null, null, null);
    }

    /**
     * Backward-compatible 8-arg constructor without {@code releaseYear} or {@code popularity}.
     */
    public SeriesMetadata(
            String source,
            long externalId,
            String titleEnglish,
            String titleRomaji,
            Integer episodes,
            String description,
            String coverImageUrl,
            Long malId) {
        this(source, externalId, titleEnglish, titleRomaji, episodes, description, coverImageUrl, malId, null, null);
    }

    /**
     * Backward-compatible 9-arg constructor without {@code popularity}.
     */
    public SeriesMetadata(
            String source,
            long externalId,
            String titleEnglish,
            String titleRomaji,
            Integer episodes,
            String description,
            String coverImageUrl,
            Long malId,
            Integer releaseYear) {
        this(source, externalId, titleEnglish, titleRomaji, episodes, description, coverImageUrl, malId, releaseYear, null);
    }

    /**
     * Returns the English title when non-blank, otherwise falls back to the Romaji title.
     *
     * @return preferred display title, or empty string if both titles are missing/blank
     */
    public String bestTitle() {
        if (titleEnglish != null && !titleEnglish.isBlank()) {
            return titleEnglish;
        }
        return titleRomaji != null ? titleRomaji : "";
    }

    /**
     * Returns {@link #bestTitle()} suffixed with {@code (YYYY)} when a valid release year is known
     * and not already present in the title (e.g., {@code "Hunter x Hunter (2011)"}).
     */
    public String titledWithVersion() {
        String base = bestTitle();
        if (base.isEmpty() || releaseYear == null || releaseYear <= 0) {
            return base;
        }
        String yearToken = String.valueOf(releaseYear);
        if (base.contains(yearToken)) {
            return base;
        }
        return base + " (" + yearToken + ")";
    }

    /**
     * Returns a disambiguation label suitable for version picker dialogs.
     */
    public String pickerLabel() {
        StringBuilder sb = new StringBuilder(titledWithVersion());
        if (episodes != null && episodes > 0) {
            sb.append(" \u2014 ").append(episodes).append(" eps");
        }
        if (malId != null && malId > 0L) {
            sb.append(" [MAL #").append(malId).append("]");
        }
        return sb.toString();
    }
}
