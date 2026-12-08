package io.github.taylan1477.trimdb.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class CreateCommentRequest {

    @NotBlank(message = "Comment body cannot be empty")
    @Size(max = 1000, message = "Comment body must be <= 1000 characters")
    private String body;
}
