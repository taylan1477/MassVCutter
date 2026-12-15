package io.github.taylan1477.trimdb.repository;

import io.github.taylan1477.trimdb.entity.RecipeReportEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface RecipeReportRepository extends JpaRepository<RecipeReportEntity, Long> {

    boolean existsByRecipeIdAndUserId(Long recipeId, Long userId);
}
