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
        Long malId
) {
    /**
     * Backward-compatible constructor deriving {@code malId} when {@code source} is {@code "mal"}.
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
                "mal".equalsIgnoreCase(source) && externalId > 0 ? externalId : null);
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
}
