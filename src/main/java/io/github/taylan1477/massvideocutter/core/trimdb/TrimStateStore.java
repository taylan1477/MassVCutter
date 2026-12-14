package io.github.taylan1477.massvideocutter.core.trimdb;

import io.github.taylan1477.massvideocutter.core.SegmentCalculator;
import io.github.taylan1477.massvideocutter.core.VolumeAnalyzer;
import io.github.taylan1477.massvideocutter.model.EpisodeTrim;
import io.github.taylan1477.massvideocutter.model.SkipSegment;
import io.github.taylan1477.massvideocutter.model.TrimRecipe;

import java.io.File;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Thread-safe in-memory store for per-file trim detection and manual marker state.
 */
public class TrimStateStore {

    private final Map<File, VolumeAnalyzer.IntroOutroResult> results = new ConcurrentHashMap<>();
    private final Map<File, List<SkipSegment>> skipSegmentsByFile = new ConcurrentHashMap<>();

    public void put(File file, VolumeAnalyzer.IntroOutroResult result) {
        if (file != null && result != null) {
            results.put(file, result);
            List<SkipSegment> inferred = SegmentCalculator.fromIntroOutro(result);
            if (!inferred.isEmpty()) {
                skipSegmentsByFile.putIfAbsent(file, inferred);
            }
        }
    }

    public void setSkipSegments(File file, List<SkipSegment> segments) {
        if (file == null) {
            return;
        }
        if (segments == null || segments.isEmpty()) {
            skipSegmentsByFile.remove(file);
        } else {
            skipSegmentsByFile.put(file, List.copyOf(segments));
        }
    }

    public List<SkipSegment> getSkipSegments(File file) {
        if (file == null) {
            return List.of();
        }
        List<SkipSegment> list = skipSegmentsByFile.get(file);
        return list != null ? list : List.of();
    }

    public void clearSkipSegments(File file) {
        if (file != null) {
            skipSegmentsByFile.remove(file);
        }
    }

    public VolumeAnalyzer.IntroOutroResult get(File file) {
        return file == null ? null : results.get(file);
    }

    public boolean contains(File file) {
        return file != null && results.containsKey(file);
    }

    public VolumeAnalyzer.IntroOutroResult remove(File file) {
        if (file == null) {
            return null;
        }
        skipSegmentsByFile.remove(file);
        return results.remove(file);
    }

    public void rename(File oldFile, File newFile) {
        if (oldFile == null || newFile == null) {
            return;
        }
        VolumeAnalyzer.IntroOutroResult existing = results.remove(oldFile);
        if (existing != null) {
            results.put(newFile, existing);
        }
        List<SkipSegment> existingSkips = skipSegmentsByFile.remove(oldFile);
        if (existingSkips != null) {
            skipSegmentsByFile.put(newFile, existingSkips);
        }
    }

    public void replaceAll(Map<File, VolumeAnalyzer.IntroOutroResult> newResults) {
        results.clear();
        skipSegmentsByFile.clear();
        if (newResults != null) {
            newResults.forEach(this::put);
        }
    }

    public Map<File, VolumeAnalyzer.IntroOutroResult> snapshot() {
        return new HashMap<>(results);
    }

    public boolean isEmpty() {
        return results.isEmpty();
    }

    /**
     * Persists manual timeline markers for the given file, normalizing end <= 0 to duration.
     */
    public void saveManualTrim(File file, double start, double end, double duration) {
        if (file == null) {
            return;
        }
        double effectiveEnd = (end <= 0 && duration > 0) ? duration : end;
        VolumeAnalyzer.IntroOutroResult result = new VolumeAnalyzer.IntroOutroResult(
                0, start, effectiveEnd, duration, start, effectiveEnd, duration
        );
        results.put(file, result);
    }

    /**
     * Applies the given trim range across all supplied video files.
     */
    public int applyToAll(List<File> files, double start, double end, File activeFile, double activeDuration) {
        if (files == null || files.isEmpty()) {
            return 0;
        }
        int count = 0;
        for (File file : files) {
            if (file == null) {
                continue;
            }
            double duration = file.equals(activeFile) ? activeDuration : 0;
            VolumeAnalyzer.IntroOutroResult result = new VolumeAnalyzer.IntroOutroResult(
                    0, start, end, duration, start, end, duration
            );
            results.put(file, result);
            count++;
        }
        return count;
    }

    /**
     * Builds a single-episode TrimRecipe for quick single-file export.
     */
    public TrimRecipe buildSingleRecipe(File file, double start, double end, double duration) {
        double effectiveEnd = end <= 0 ? duration : end;

        TrimRecipe recipe = new TrimRecipe();
        recipe.setSeries("Single Export");
        recipe.setVersion(1);

        EpisodeTrim ep = new EpisodeTrim();
        ep.setEp(EpisodeMatcher.extractEpisodeNumber(file.getName(), null));
        ep.setDuration(duration);
        ep.setIntroEnd(start);
        ep.setOutroStart(effectiveEnd);
        ep.setOutroEnd(duration);
        List<SkipSegment> skips = getSkipSegments(file);
        if (!skips.isEmpty()) {
            ep.setSkipSegments(skips);
        }

        recipe.getEpisodes().add(ep);
        return recipe;
    }
}
