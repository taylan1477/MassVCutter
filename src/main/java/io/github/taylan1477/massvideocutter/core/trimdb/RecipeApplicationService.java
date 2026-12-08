package io.github.taylan1477.massvideocutter.core.trimdb;

import io.github.taylan1477.massvideocutter.core.VolumeAnalyzer;
import io.github.taylan1477.massvideocutter.model.EpisodeTrim;
import io.github.taylan1477.massvideocutter.model.TrimRecipe;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Matches a TrimRecipe against loaded local video files and populates {@link TrimStateStore}.
 */
public class RecipeApplicationService {

    @FunctionalInterface
    public interface DurationProvider {
        double getDuration(File file) throws Exception;
    }

    public record MatchedVideo(File file, EpisodeTrim episode, VolumeAnalyzer.IntroOutroResult result) {}

    public record ApplySummary(int totalFiles, int matchedCount, List<MatchedVideo> matches, List<String> errors) {}

    private final EpisodeMatcher matcher;

    public RecipeApplicationService() {
        this(new EpisodeMatcher());
    }

    public RecipeApplicationService(EpisodeMatcher matcher) {
        this.matcher = matcher;
    }

    public ApplySummary applyRecipe(
            TrimRecipe recipe,
            List<File> files,
            DurationProvider durationProvider,
            TrimStateStore stateStore) {

        List<MatchedVideo> matches = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        if (recipe == null || recipe.getEpisodes() == null || files == null || files.isEmpty()) {
            return new ApplySummary(files == null ? 0 : files.size(), 0, matches, errors);
        }

        for (File file : files) {
            try {
                double duration = durationProvider.getDuration(file);
                Optional<EpisodeTrim> matchOpt = matcher.match(file, duration, recipe.getEpisodes(), recipe.getSeries());
                if (matchOpt.isPresent()) {
                    EpisodeTrim matchedEp = matchOpt.get();
                    double introStart = matchedEp.getIntroStart() != null ? matchedEp.getIntroStart() : -1;
                    double introEnd = matchedEp.getIntroEnd() != null ? matchedEp.getIntroEnd() : -1;
                    double outroStart = matchedEp.getOutroStart() != null ? matchedEp.getOutroStart() : -1;
                    double outroEnd = matchedEp.getOutroEnd() != null ? matchedEp.getOutroEnd() : -1;

                    double trimStart = (introEnd != -1) ? introEnd : 0;
                    double trimEnd = (outroStart != -1) ? outroStart : duration;

                    VolumeAnalyzer.IntroOutroResult result = new VolumeAnalyzer.IntroOutroResult(
                            introStart, introEnd, outroStart, outroEnd, trimStart, trimEnd, duration
                    );
                    stateStore.put(file, result);
                    matches.add(new MatchedVideo(file, matchedEp, result));
                }
            } catch (Exception ex) {
                errors.add(file.getName() + ": " + ex.getMessage());
            }
        }

        return new ApplySummary(files.size(), matches.size(), matches, errors);
    }
}
