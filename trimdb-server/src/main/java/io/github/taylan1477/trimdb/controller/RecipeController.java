package io.github.taylan1477.trimdb.controller;

import io.github.taylan1477.trimdb.entity.TrimRecipeEntity;
import io.github.taylan1477.trimdb.repository.TrimRecipeRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/recipes")
public class RecipeController {

    private final TrimRecipeRepository repository;

    @Autowired
    public RecipeController(TrimRecipeRepository repository) {
        this.repository = repository;
    }

    @GetMapping
    public List<TrimRecipeEntity> getAllRecipes(@RequestParam(required = false) String series) {
        if (series != null && !series.isEmpty()) {
            return repository.findBySeriesContainingIgnoreCase(series);
        }
        return repository.findAll();
    }

    @GetMapping("/{id}")
    public ResponseEntity<TrimRecipeEntity> getRecipeById(@PathVariable Long id) {
        return repository.findById(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping
    public TrimRecipeEntity createRecipe(@RequestBody TrimRecipeEntity recipe) {
        if (recipe.getEpisodes() != null) {
            recipe.setEpisodeCount(recipe.getEpisodes().size());
        }
        return repository.save(recipe);
    }

    // ── Community Endpoints ────────────────────────────────────────────────────

    /** Increment download count when a recipe is applied. */
    @PostMapping("/{id}/download")
    public ResponseEntity<Map<String, Object>> incrementDownload(@PathVariable Long id) {
        return repository.findById(id).map(recipe -> {
            recipe.setDownloadCount(recipe.getDownloadCount() + 1);
            repository.save(recipe);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("downloadCount", recipe.getDownloadCount());
            return ResponseEntity.ok(body);
        }).orElse(ResponseEntity.notFound().build());
    }

    /** Submit a 1-5 star rating for a recipe. */
    @PostMapping("/{id}/rate")
    public ResponseEntity<Map<String, Object>> rateRecipe(
            @PathVariable Long id,
            @RequestParam int score) {

        if (score < 1 || score > 5) {
            return ResponseEntity.badRequest().build();
        }
        return repository.findById(id).map(recipe -> {
            recipe.setRatingSum(recipe.getRatingSum() + score);
            recipe.setRatingCount(recipe.getRatingCount() + 1);
            repository.save(recipe);
            double avg = recipe.getRatingSum() / recipe.getRatingCount();
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("averageRating", Math.round(avg * 10.0) / 10.0);
            body.put("ratingCount", recipe.getRatingCount());
            return ResponseEntity.ok(body);
        }).orElse(ResponseEntity.notFound().build());
    }

    /** Report a recipe as having incorrect timings. */
    @PostMapping("/{id}/report")
    public ResponseEntity<Map<String, Object>> reportRecipe(@PathVariable Long id) {
        return repository.findById(id).map(recipe -> {
            recipe.setReportCount(recipe.getReportCount() + 1);
            repository.save(recipe);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("reportCount", recipe.getReportCount());
            return ResponseEntity.ok(body);
        }).orElse(ResponseEntity.notFound().build());
    }

    /** Get popular recipes: top by downloads + top by rating, merged and deduplicated. */
    @GetMapping("/popular")
    public List<TrimRecipeEntity> getPopularRecipes() {
        // LinkedHashMap preserves insertion order and deduplicates by ID
        Map<Long, TrimRecipeEntity> seen = new LinkedHashMap<>();
        repository.findTop20ByOrderByDownloadCountDesc().forEach(r -> seen.put(r.getId(), r));
        repository.findTopRated().forEach(r -> seen.putIfAbsent(r.getId(), r));
        return new ArrayList<>(seen.values());
    }
}
