package io.github.taylan1477.massvideocutter.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * Represents an interval inside an episode (such as an Opening, Ending, Recap, or Preview)
 * to be removed while keeping surrounding segments (such as a Cold Open or Post-Credits scene).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SkipSegment(double start, double end, SegmentType type) {

    public enum SegmentType {
        OP, ED, RECAP, PREVIEW, OTHER
    }

    public SkipSegment {
        if (type == null) {
            type = SegmentType.OTHER;
        }
    }

    public double duration() {
        return Math.max(0.0, end - start);
    }
}
