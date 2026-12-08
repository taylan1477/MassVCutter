package io.github.taylan1477.trimdb.dto;

public record AuthResponse(
        String token,
        UserProfileDto user
) {}
