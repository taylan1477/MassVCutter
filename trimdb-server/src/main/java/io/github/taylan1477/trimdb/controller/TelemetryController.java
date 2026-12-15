package io.github.taylan1477.trimdb.controller;

import io.github.taylan1477.trimdb.dto.TelemetryEventRequest;
import io.github.taylan1477.trimdb.dto.TelemetrySummaryResponse;
import io.github.taylan1477.trimdb.entity.TelemetryEventEntity;
import io.github.taylan1477.trimdb.repository.TelemetryEventRepository;
import io.github.taylan1477.trimdb.security.AuthenticatedUser;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/telemetry")
public class TelemetryController {

    private static final double MAX_SECONDS_PER_VIDEO = 600.0;
    private static final long DAILY_USER_VIDEO_CAP = 500L;

    private final TelemetryEventRepository repository;

    public TelemetryController(TelemetryEventRepository repository) {
        this.repository = repository;
    }

    @PostMapping("/events")
    public ResponseEntity<Map<String, Object>> recordEvent(
            @Valid @RequestBody TelemetryEventRequest request,
            @AuthenticationPrincipal AuthenticatedUser authUser) {

        if (request.getSecondsSaved() > request.getVideosTrimmed() * MAX_SECONDS_PER_VIDEO) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "VALIDATION_FAILED",
                    "message", "secondsSaved exceeds realistic per-video limit (max 600s per video)"
            ));
        }

        if (authUser != null) {
            long recentVideos = repository.sumVideosTrimmedByUserSince(
                    authUser.id(), LocalDateTime.now().minusHours(24));
            if (recentVideos + request.getVideosTrimmed() > DAILY_USER_VIDEO_CAP) {
                return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(Map.of(
                        "error", "TELEMETRY_DAILY_CAP",
                        "message", "Daily telemetry limit exceeded for account"
                ));
            }
        }

        TelemetryEventEntity event = new TelemetryEventEntity();
        event.setUserId(authUser != null ? authUser.id() : null);
        event.setVideosTrimmed(request.getVideosTrimmed());
        event.setSecondsSaved(request.getSecondsSaved());
        event.setBytesSaved(request.getBytesSaved() != null ? request.getBytesSaved() : 0L);
        event.setTrimMethod(request.getTrimMethod() != null && !request.getTrimMethod().isBlank()
                ? request.getTrimMethod().trim()
                : "UNKNOWN");
        event.setAppVersion(request.getAppVersion());

        TelemetryEventEntity saved = repository.save(event);
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                "id", saved.getId(),
                "status", "recorded"
        ));
    }

    @GetMapping("/summary")
    public TelemetrySummaryResponse getGlobalSummary() {
        return toSummary(repository.aggregateGlobal());
    }

    @GetMapping("/me")
    public ResponseEntity<TelemetrySummaryResponse> getMySummary(
            @AuthenticationPrincipal AuthenticatedUser authUser) {
        if (authUser == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        return ResponseEntity.ok(toSummary(repository.aggregateByUserId(authUser.id())));
    }

    private TelemetrySummaryResponse toSummary(List<Object[]> rows) {
        if (rows == null || rows.isEmpty() || rows.get(0) == null) {
            return new TelemetrySummaryResponse(0L, 0L, 0.0, 0L);
        }
        Object[] row = rows.get(0);
        long events = ((Number) row[0]).longValue();
        long videos = ((Number) row[1]).longValue();
        double seconds = ((Number) row[2]).doubleValue();
        long bytes = ((Number) row[3]).longValue();
        return new TelemetrySummaryResponse(events, videos, Math.round(seconds * 10.0) / 10.0, bytes);
    }
}
