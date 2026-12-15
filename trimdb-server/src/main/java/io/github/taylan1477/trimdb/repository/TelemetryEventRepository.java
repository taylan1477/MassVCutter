package io.github.taylan1477.trimdb.repository;

import io.github.taylan1477.trimdb.entity.TelemetryEventEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

@Repository
public interface TelemetryEventRepository extends JpaRepository<TelemetryEventEntity, Long> {

    @Query("SELECT COUNT(e), COALESCE(SUM(e.videosTrimmed), 0), COALESCE(SUM(e.secondsSaved), 0.0), COALESCE(SUM(e.bytesSaved), 0) FROM TelemetryEventEntity e")
    List<Object[]> aggregateGlobal();

    @Query("SELECT COUNT(e), COALESCE(SUM(e.videosTrimmed), 0), COALESCE(SUM(e.secondsSaved), 0.0), COALESCE(SUM(e.bytesSaved), 0) FROM TelemetryEventEntity e WHERE e.userId = :userId")
    List<Object[]> aggregateByUserId(@Param("userId") Long userId);

    @Query("SELECT COALESCE(SUM(e.videosTrimmed), 0L) FROM TelemetryEventEntity e WHERE e.userId = :userId AND e.createdAt >= :since")
    long sumVideosTrimmedByUserSince(@Param("userId") Long userId, @Param("since") LocalDateTime since);

    @Query("SELECT e.userId, COALESCE(SUM(e.videosTrimmed), 0), COALESCE(SUM(e.secondsSaved), 0.0) "
            + "FROM TelemetryEventEntity e WHERE e.userId IS NOT NULL "
            + "GROUP BY e.userId ORDER BY COALESCE(SUM(e.videosTrimmed), 0) DESC, COALESCE(SUM(e.secondsSaved), 0.0) DESC")
    List<Object[]> findTrimmerStats();
}
