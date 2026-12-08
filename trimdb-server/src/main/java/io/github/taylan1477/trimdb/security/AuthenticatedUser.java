package io.github.taylan1477.trimdb.security;

public record AuthenticatedUser(
        Long id,
        String email,
        String displayName,
        String role
) {}
