package io.github.taylan1477.trimdb.entity;

import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

@Data
@Entity
@Table(name = "telemetry_events")
public class TelemetryEventEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id")
    private Long userId;

    @Column(name = "videos_trimmed", nullable = false)
    private Integer videosTrimmed;

    @Column(name = "seconds_saved", nullable = false)
    private Double secondsSaved;

    @Column(name = "bytes_saved", nullable = false)
    private Long bytesSaved = 0L;

    @Column(name = "trim_method", nullable = false, length = 64)
    private String trimMethod = "UNKNOWN";

    @Column(name = "app_version", length = 32)
    private String appVersion;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;
}
