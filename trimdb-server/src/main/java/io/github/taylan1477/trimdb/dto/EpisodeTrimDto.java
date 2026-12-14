package io.github.taylan1477.trimdb.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class EpisodeTrimDto {

    @JsonProperty("ep")
    @NotNull(message = "Episode number is required")
    @Min(value = 1, message = "Episode number must be >= 1")
    @Max(value = 100000, message = "Episode number must be <= 100000")
    private Integer episode;

    @Size(max = 255, message = "Episode title must be <= 255 characters")
    private String title;

    @NotNull(message = "Episode duration is required")
    @Positive(message = "Episode duration must be > 0")
    private Double duration;

    @PositiveOrZero(message = "introStart must be >= 0")
    private Double introStart;

    @PositiveOrZero(message = "introEnd must be >= 0")
    private Double introEnd;

    @PositiveOrZero(message = "outroStart must be >= 0")
    private Double outroStart;

    @PositiveOrZero(message = "outroEnd must be >= 0")
    private Double outroEnd;

    @Valid
    @Size(max = 20, message = "At most 20 skip segments per episode")
    private List<SkipSegmentDto> skipSegments;

    @AssertTrue(message = "introEnd must be >= introStart")
    public boolean isIntroRangeValid() {
        if (introStart == null || introEnd == null) {
            return true;
        }
        return introEnd >= introStart;
    }

    @AssertTrue(message = "outroEnd must be >= outroStart")
    public boolean isOutroRangeValid() {
        if (outroStart == null || outroEnd == null) {
            return true;
        }
        return outroEnd >= outroStart;
    }
}
