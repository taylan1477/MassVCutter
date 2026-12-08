package io.github.taylan1477.massvideocutter.core;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Learns a reusable intro/outro timing and frame-hash template from a sample episode
 * and projects it onto target episodes in a batch.
 */
public class TemplateLearner {

    private static final double TRIM_SAFETY_PADDING_SEC = 2.0;

    /**
     * Captured intro/outro structure and reference frame hashes for an episode series.
     *
     * @param introStartOffset     seconds from video start where intro begins ({@code -1} if absent)
     * @param introDuration        duration of the intro in seconds ({@code 0} if absent)
     * @param outroDistanceFromEnd seconds from video end back to where outro begins ({@code -1} if absent)
     * @param outroDuration        duration of the outro in seconds ({@code 0} if absent)
     * @param introFrameHash       64-bit dHash of a representative intro frame
     * @param outroFrameHash       64-bit dHash of a representative outro frame
     */
    public record EpisodeTemplate(
            double introStartOffset,
            double introDuration,
            double outroDistanceFromEnd,
            double outroDuration,
            long introFrameHash,
            long outroFrameHash) {
    }

    /**
     * Builds an {@link EpisodeTemplate} from a sample episode's duration, detected intro/outro
     * segments, and reference frame hashes.
     *
     * @param videoDuration sample episode duration in seconds (must be {@code > 0})
     * @param sampleResult  detected intro/outro result for the sample episode
     * @param introHash     64-bit dHash of the sample intro frame
     * @param outroHash     64-bit dHash of the sample outro frame
     * @return learned episode template
     */
    public EpisodeTemplate learnFromEpisode(
            double videoDuration,
            VolumeAnalyzer.IntroOutroResult sampleResult,
            long introHash,
            long outroHash) {
        if (!Double.isFinite(videoDuration) || videoDuration <= 0.0) {
            throw new IllegalArgumentException("videoDuration must be finite and > 0");
        }
        if (sampleResult == null) {
            throw new IllegalArgumentException("sampleResult must not be null");
        }

        double introStartOffset = -1.0;
        double introDuration = 0.0;
        if (sampleResult.introStart >= 0.0 && sampleResult.introEnd > sampleResult.introStart) {
            introStartOffset = clamp(sampleResult.introStart, 0.0, videoDuration);
            double clampedIntroEnd = clamp(sampleResult.introEnd, introStartOffset, videoDuration);
            introDuration = clampedIntroEnd - introStartOffset;
        }

        double outroDistanceFromEnd = -1.0;
        double outroDuration = 0.0;
        if (sampleResult.outroStart >= 0.0 && sampleResult.outroEnd > sampleResult.outroStart) {
            double clampedOutroStart = clamp(sampleResult.outroStart, 0.0, videoDuration);
            double clampedOutroEnd = clamp(sampleResult.outroEnd, clampedOutroStart, videoDuration);
            outroDistanceFromEnd = videoDuration - clampedOutroStart;
            outroDuration = clampedOutroEnd - clampedOutroStart;
        }

        return new EpisodeTemplate(
                introStartOffset,
                introDuration,
                outroDistanceFromEnd,
                outroDuration,
                introHash,
                outroHash
        );
    }

    /**
     * Projects an {@link EpisodeTemplate} onto a target episode duration with offset clamping
     * to guarantee valid, non-overlapping segment and trim bounds.
     *
     * @param template       learned episode template
     * @param targetDuration target episode duration in seconds (must be {@code > 0})
     * @return projected intro/outro detection result for the target episode
     */
    public VolumeAnalyzer.IntroOutroResult applyToEpisode(EpisodeTemplate template, double targetDuration) {
        if (template == null) {
            throw new IllegalArgumentException("template must not be null");
        }
        if (!Double.isFinite(targetDuration) || targetDuration <= 0.0) {
            throw new IllegalArgumentException("targetDuration must be finite and > 0");
        }

        double introStart = -1.0;
        double introEnd = -1.0;
        if (template.introStartOffset() >= 0.0 && template.introDuration() > 0.0) {
            double projectedStart = clamp(template.introStartOffset(), 0.0, targetDuration);
            double projectedEnd = clamp(projectedStart + template.introDuration(), projectedStart, targetDuration);
            if (projectedEnd > projectedStart) {
                introStart = projectedStart;
                introEnd = projectedEnd;
            }
        }

        double outroStart = -1.0;
        double outroEnd = -1.0;
        if (template.outroDistanceFromEnd() >= 0.0 && template.outroDuration() > 0.0) {
            double minAllowedStart = introEnd >= 0.0 ? introEnd : 0.0;
            double projectedStart = clamp(targetDuration - template.outroDistanceFromEnd(), minAllowedStart, targetDuration);
            double projectedEnd = clamp(projectedStart + template.outroDuration(), projectedStart, targetDuration);
            if (projectedEnd > projectedStart) {
                outroStart = projectedStart;
                outroEnd = projectedEnd;
            }
        }

        double trimStart = introEnd >= 0.0 ? Math.min(targetDuration, introEnd + TRIM_SAFETY_PADDING_SEC) : 0.0;
        double trimEnd = outroStart >= 0.0 ? Math.max(0.0, outroStart - TRIM_SAFETY_PADDING_SEC) : targetDuration;

        // Keep trimStart <= trimEnd even on short videos where the safety padding overlaps
        if (trimStart > trimEnd) {
            if (outroStart >= 0.0 && introEnd >= 0.0) {
                trimStart = Math.min(introEnd, outroStart);
                trimEnd = Math.max(trimStart, outroStart);
            } else {
                trimStart = Math.min(trimStart, trimEnd);
            }
        }

        return new VolumeAnalyzer.IntroOutroResult(
                introStart,
                introEnd,
                outroStart,
                outroEnd,
                trimStart,
                trimEnd,
                targetDuration
        );
    }

    /**
     * Applies an {@link EpisodeTemplate} to every episode in a batch.
     *
     * @param template        learned episode template
     * @param targetDurations map of episode files to their durations in seconds
     * @return ordered map from each episode file to its projected {@link VolumeAnalyzer.IntroOutroResult}
     */
    public Map<File, VolumeAnalyzer.IntroOutroResult> applyToBatch(
            EpisodeTemplate template,
            Map<File, Double> targetDurations) {
        if (template == null) {
            throw new IllegalArgumentException("template must not be null");
        }
        if (targetDurations == null) {
            throw new IllegalArgumentException("targetDurations must not be null");
        }

        Map<File, VolumeAnalyzer.IntroOutroResult> results = new LinkedHashMap<>();
        for (Map.Entry<File, Double> entry : targetDurations.entrySet()) {
            File file = entry.getKey();
            Double duration = entry.getValue();
            if (file == null) {
                throw new IllegalArgumentException("targetDurations must not contain null file keys");
            }
            if (duration == null) {
                throw new IllegalArgumentException("targetDurations must not contain null duration for " + file.getName());
            }
            results.put(file, applyToEpisode(template, duration));
        }
        return results;
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }
}
