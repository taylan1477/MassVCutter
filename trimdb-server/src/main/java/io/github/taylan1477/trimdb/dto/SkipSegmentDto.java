package io.github.taylan1477.trimdb.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import lombok.Data;

@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class SkipSegmentDto {

    @NotNull(message = "Skip segment start is required")
    @PositiveOrZero(message = "Skip segment start must be >= 0")
    private Double start;

    @NotNull(message = "Skip segment end is required")
    @Positive(message = "Skip segment end must be > 0")
    private Double end;

    @NotNull(message = "Skip segment type is required")
    @Pattern(regexp = "^(OP|ED|RECAP|PREVIEW|OTHER)$", message = "Invalid skip segment type")
    private String type;

    @AssertTrue(message = "Skip segment end must be > start")
    public boolean isRangeValid() {
        if (start == null || end == null) {
            return true;
        }
        return end > start;
    }
}
