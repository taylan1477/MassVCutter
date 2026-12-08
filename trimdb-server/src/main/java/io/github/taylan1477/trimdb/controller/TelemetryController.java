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

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/telemetry")
public class TelemetryController {

    private final TelemetryEventRepository repository;

    public TelemetryController(TelemetryEventRepository repository) {
        this.repository = repository;
    }

    @PostMapping("/events")
    public ResponseEntity<Map<String, Object>> recordEvent(
            @Valid @RequestBody TelemetryEventRequest request,
            @AuthenticationPrincipal AuthenticatedUser authUser) {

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
