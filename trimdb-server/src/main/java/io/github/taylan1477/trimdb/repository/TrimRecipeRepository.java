package io.github.taylan1477.trimdb.repository;

import io.github.taylan1477.trimdb.entity.TrimRecipeEntity;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface TrimRecipeRepository extends JpaRepository<TrimRecipeEntity, Long> {
    List<TrimRecipeEntity> findTop100BySeriesContainingIgnoreCaseOrderByCreatedDesc(String series);

    List<TrimRecipeEntity> findTop100ByOrderByCreatedDesc();

    List<TrimRecipeEntity> findByOwnerUserIdOrderByCreatedDesc(Long ownerUserId);

    long countByOwnerUserId(Long ownerUserId);

    List<TrimRecipeEntity> findTop20ByOrderByDownloadCountDesc();

    @Query("SELECT r FROM TrimRecipeEntity r WHERE r.ratingCount > 0 ORDER BY (r.ratingSum / r.ratingCount) DESC")
    List<TrimRecipeEntity> findTopRated(Pageable pageable);

    @Query("SELECT r.ownerUserId, COUNT(r), COALESCE(SUM(r.downloadCount), 0) "
            + "FROM TrimRecipeEntity r WHERE r.ownerUserId IS NOT NULL "
            + "GROUP BY r.ownerUserId ORDER BY COUNT(r) DESC, COALESCE(SUM(r.downloadCount), 0) DESC")
    List<Object[]> findCreatorStats();
}
