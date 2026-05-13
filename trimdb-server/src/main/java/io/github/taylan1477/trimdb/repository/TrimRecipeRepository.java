package io.github.taylan1477.trimdb.repository;

import io.github.taylan1477.trimdb.entity.TrimRecipeEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface TrimRecipeRepository extends JpaRepository<TrimRecipeEntity, Long> {
    List<TrimRecipeEntity> findBySeriesContainingIgnoreCase(String series);

    // Popular: top by downloads
    List<TrimRecipeEntity> findTop20ByOrderByDownloadCountDesc();

    // Popular: top by rating (ratingSum/ratingCount where ratingCount > 0)
    @Query("SELECT r FROM TrimRecipeEntity r WHERE r.ratingCount > 0 ORDER BY (r.ratingSum / r.ratingCount) DESC")
    List<TrimRecipeEntity> findTopRated();
}
