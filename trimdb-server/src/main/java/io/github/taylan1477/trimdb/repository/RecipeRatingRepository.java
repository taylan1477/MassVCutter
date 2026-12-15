package io.github.taylan1477.trimdb.repository;

import io.github.taylan1477.trimdb.entity.RecipeRatingEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface RecipeRatingRepository extends JpaRepository<RecipeRatingEntity, Long> {

    Optional<RecipeRatingEntity> findByRecipeIdAndUserId(Long recipeId, Long userId);
}
