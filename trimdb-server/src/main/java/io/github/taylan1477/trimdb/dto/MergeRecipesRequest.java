package io.github.taylan1477.trimdb.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

@Data
public class MergeRecipesRequest {

    @NotEmpty(message = "sourceRecipeIds cannot be empty")
    @Size(min = 2, max = 20, message = "Provide between 2 and 20 recipe IDs to merge")
    private List<Long> sourceRecipeIds;

    @NotBlank(message = "Merged series name is required")
    @Size(max = 200, message = "Series name must be <= 200 characters")
    private String series;

    @Size(max = 1000, message = "Description must be <= 1000 characters")
    private String description;
}
