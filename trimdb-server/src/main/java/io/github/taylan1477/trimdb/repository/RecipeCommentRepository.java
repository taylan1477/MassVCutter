package io.github.taylan1477.trimdb.repository;

import io.github.taylan1477.trimdb.entity.RecipeCommentEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface RecipeCommentRepository extends JpaRepository<RecipeCommentEntity, Long> {
    List<RecipeCommentEntity> findByRecipeIdOrderByCreatedAtDesc(Long recipeId);
}
