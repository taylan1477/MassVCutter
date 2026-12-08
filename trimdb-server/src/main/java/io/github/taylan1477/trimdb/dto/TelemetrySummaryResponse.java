package io.github.taylan1477.trimdb.dto;

public record TelemetrySummaryResponse(
        long totalEvents,
        long totalVideosTrimmed,
        double totalSecondsSaved,
        long totalBytesSaved
) {}
