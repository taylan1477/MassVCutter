package io.github.taylan1477.trimdb.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class UpdateRecipeRequest {

    @NotBlank(message = "Series name is required")
    @Size(max = 200, message = "Series name must be <= 200 characters")
    private String series;

    @Size(max = 1000, message = "Description must be <= 1000 characters")
    private String description;

    @Size(max = 500, message = "Change note must be <= 500 characters")
    private String changeNote;

    @NotEmpty(message = "At least one episode is required")
    @Size(max = 5000, message = "Too many episodes in a single recipe (max 5000)")
    @Valid
    private List<EpisodeTrimDto> episodes;
}
