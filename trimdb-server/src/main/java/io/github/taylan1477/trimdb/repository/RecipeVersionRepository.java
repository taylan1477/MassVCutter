package io.github.taylan1477.trimdb.repository;

import io.github.taylan1477.trimdb.entity.RecipeVersionEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface RecipeVersionRepository extends JpaRepository<RecipeVersionEntity, Long> {
    List<RecipeVersionEntity> findByRecipeIdOrderByVersionNumberDesc(Long recipeId);
}
