package io.github.taylan1477.massvideocutter.core.trimdb;

import io.github.taylan1477.massvideocutter.model.EpisodeTrim;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Merges episode trim entries by episode number, sorted ascending.
 */
public final class RecipeEpisodeMerger {

    private RecipeEpisodeMerger() {}

    /**
     * Combines existing recipe episodes with newly detected/edited episodes.
     * Matching episode numbers from {@code incoming} override {@code existing},
     * while all non-overlapping episodes are preserved in ascending episode order.
     */
    public static List<EpisodeTrim> mergeEpisodes(List<EpisodeTrim> existing, List<EpisodeTrim> incoming) {
        Map<Integer, EpisodeTrim> byEp = new TreeMap<>();
        if (existing != null) {
            for (EpisodeTrim ep : existing) {
                if (ep != null && ep.getEp() > 0) {
                    byEp.put(ep.getEp(), ep);
                }
            }
        }
        if (incoming != null) {
            for (EpisodeTrim ep : incoming) {
                if (ep != null && ep.getEp() > 0) {
                    byEp.put(ep.getEp(), ep);
                }
            }
        }
        return new ArrayList<>(byEp.values());
    }
}
