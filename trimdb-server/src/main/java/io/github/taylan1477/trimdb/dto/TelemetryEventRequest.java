package io.github.taylan1477.trimdb.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class TelemetryEventRequest {

    @NotNull(message = "videosTrimmed is required")
    @Min(value = 1, message = "videosTrimmed must be >= 1")
    @Max(value = 10000, message = "videosTrimmed must be <= 10000")
    private Integer videosTrimmed;

    @NotNull(message = "secondsSaved is required")
    @PositiveOrZero(message = "secondsSaved must be >= 0")
    private Double secondsSaved;

    @PositiveOrZero(message = "bytesSaved must be >= 0")
    private Long bytesSaved = 0L;

    @Size(max = 64, message = "trimMethod must be <= 64 characters")
    private String trimMethod = "UNKNOWN";

    @Size(max = 32, message = "appVersion must be <= 32 characters")
    private String appVersion;
}
