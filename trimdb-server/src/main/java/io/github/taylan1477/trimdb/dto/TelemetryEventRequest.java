package io.github.taylan1477.trimdb.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class TelemetryEventRequest {

    @NotNull(message = "videosTrimmed is required")
    @Min(value = 1, message = "videosTrimmed must be >= 1")
    @Max(value = 200, message = "videosTrimmed must be <= 200 per batch")
    private Integer videosTrimmed;

    @NotNull(message = "secondsSaved is required")
    @PositiveOrZero(message = "secondsSaved must be >= 0")
    @DecimalMax(value = "120000.0", message = "secondsSaved must be <= 120000.0 per batch")
    private Double secondsSaved;

    @PositiveOrZero(message = "bytesSaved must be >= 0")
    @Max(value = 214748364800L, message = "bytesSaved must be <= 200 GiB per batch")
    private Long bytesSaved = 0L;

    @Pattern(regexp = "^[A-Z0-9_]{1,64}$", message = "trimMethod must match ^[A-Z0-9_]{1,64}$")
    private String trimMethod = "UNKNOWN";

    @Size(max = 32, message = "appVersion must be <= 32 characters")
    private String appVersion;
}
