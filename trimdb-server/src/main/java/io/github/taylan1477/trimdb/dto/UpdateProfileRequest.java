package io.github.taylan1477.trimdb.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class UpdateProfileRequest {

    @NotBlank(message = "Display name is required")
    @Size(max = 150, message = "Display name must be <= 150 characters")
    private String displayName;

    @Size(max = 500, message = "Bio must be <= 500 characters")
    private String bio;

    @Size(max = 512, message = "Avatar URL must be <= 512 characters")
    @Pattern(regexp = "^$|^https://.*$", message = "avatarUrl must start with https://")
    private String avatarUrl;

    @Size(max = 80, message = "Custom title must be <= 80 characters")
    private String customTitle;
}
