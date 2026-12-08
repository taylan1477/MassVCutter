package io.github.taylan1477.trimdb.dto;

public record UserProfileDto(
        Long id,
        String email,
        String displayName,
        String avatarUrl,
        String role
) {}
