package io.github.taylan1477.trimdb.controller;

import io.github.taylan1477.trimdb.dto.CreateRecipeRequest;
import io.github.taylan1477.trimdb.dto.EpisodeTrimDto;
import io.github.taylan1477.trimdb.dto.MergeRecipesRequest;
import io.github.taylan1477.trimdb.dto.RecipeVersionDto;
import io.github.taylan1477.trimdb.dto.UpdateRecipeRequest;
import io.github.taylan1477.trimdb.entity.EpisodeTrimEntity;
import io.github.taylan1477.trimdb.entity.RecipeRatingEntity;
import io.github.taylan1477.trimdb.entity.RecipeReportEntity;
import io.github.taylan1477.trimdb.entity.RecipeVersionEntity;
import io.github.taylan1477.trimdb.entity.TrimRecipeEntity;
import io.github.taylan1477.trimdb.repository.RecipeRatingRepository;
import io.github.taylan1477.trimdb.repository.RecipeReportRepository;
import io.github.taylan1477.trimdb.repository.RecipeVersionRepository;
import io.github.taylan1477.trimdb.repository.TrimRecipeRepository;
import io.github.taylan1477.trimdb.security.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import tools.jackson.databind.ObjectMapper;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

@RestController
@RequestMapping("/api/recipes")
public class RecipeController {

    private static final long DOWNLOAD_DEDUP_WINDOW_MS = 3_600_000L;
    private static final int MAX_DEDUP_ENTRIES = 10_000;

    private final TrimRecipeRepository repository;
    private final RecipeVersionRepository versionRepository;
    private final RecipeRatingRepository ratingRepository;
    private final RecipeReportRepository reportRepository;
    private final ObjectMapper objectMapper;
    private final ConcurrentHashMap<String, Long> downloadDedupCache = new ConcurrentHashMap<>();

    @Autowired
    public RecipeController(
            TrimRecipeRepository repository,
            RecipeVersionRepository versionRepository,
            RecipeRatingRepository ratingRepository,
            RecipeReportRepository reportRepository,
            ObjectMapper objectMapper) {
        this.repository = repository;
        this.versionRepository = versionRepository;
        this.ratingRepository = ratingRepository;
        this.reportRepository = reportRepository;
        this.objectMapper = objectMapper;
    }

    public void resetDownloadDedupCache() {
        downloadDedupCache.clear();
    }

    @GetMapping
    public List<TrimRecipeEntity> getAllRecipes(@RequestParam(required = false) String series) {
        if (series != null && !series.isBlank()) {
            return repository.findTop100BySeriesContainingIgnoreCaseOrderByCreatedDesc(series.trim());
        }
        return repository.findTop100ByOrderByCreatedDesc();
    }

    @GetMapping("/{id}")
    public ResponseEntity<TrimRecipeEntity> getRecipeById(@PathVariable Long id) {
        return repository.findById(id)
                .map(ResponseEntity::ok)
                .orElse(ResponseEntity.notFound().build());
    }

    @PostMapping
    public ResponseEntity<?> createRecipe(
            @Valid @RequestBody CreateRecipeRequest request,
            @AuthenticationPrincipal AuthenticatedUser authUser) {
        if (authUser == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "UNAUTHORIZED", "message", "Authentication required"));
        }
        TrimRecipeEntity entity = new TrimRecipeEntity();
        entity.setVersion(1);
        entity.setSeries(request.getSeries().trim());
        entity.setDescription(request.getDescription());
        String contributor = (authUser.displayName() != null && !authUser.displayName().isBlank())
                ? authUser.displayName().trim() : "Anonymous";
        entity.setContributor(contributor);
        entity.setOwnerUserId(authUser.id());
        entity.setUpdatedAt(LocalDateTime.now());

        List<EpisodeTrimEntity> episodes = toEpisodeEntities(request.getEpisodes());
        entity.setEpisodes(episodes);
        entity.setEpisodeCount(episodes.size());

        TrimRecipeEntity saved = repository.save(entity);
        return ResponseEntity.status(HttpStatus.CREATED).body(saved);
    }

    @PutMapping("/{id}")
    @Transactional
    public ResponseEntity<?> updateRecipe(
            @PathVariable Long id,
            @Valid @RequestBody UpdateRecipeRequest request,
            @AuthenticationPrincipal AuthenticatedUser authUser) {
        var opt = repository.findById(id);
        if (opt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        TrimRecipeEntity recipe = opt.get();
        if (!isOwnerOrAdmin(recipe, authUser)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("error", "FORBIDDEN", "message", "Only the recipe owner can update this recipe"));
        }

        // Snapshot previous version before mutating
        RecipeVersionEntity snapshot = new RecipeVersionEntity();
        snapshot.setRecipeId(recipe.getId());
        snapshot.setVersionNumber(recipe.getVersion() != null ? recipe.getVersion() : 1);
        snapshot.setSeries(recipe.getSeries());
        snapshot.setDescription(recipe.getDescription());
        snapshot.setEpisodeCount(recipe.getEpisodeCount());
        snapshot.setEpisodesJson(objectMapper.writeValueAsString(recipe.getEpisodes()));
        snapshot.setEditedByUserId(authUser.id());
        snapshot.setChangeNote(request.getChangeNote());
        versionRepository.save(snapshot);

        int currentVer = recipe.getVersion() != null ? recipe.getVersion() : 1;
        recipe.setVersion(currentVer + 1);
        recipe.setSeries(request.getSeries().trim());
        recipe.setDescription(request.getDescription());
        recipe.setUpdatedAt(LocalDateTime.now());

        List<EpisodeTrimEntity> updatedEpisodes = toEpisodeEntities(request.getEpisodes());
        recipe.getEpisodes().clear();
        recipe.getEpisodes().addAll(updatedEpisodes);
        recipe.setEpisodeCount(updatedEpisodes.size());

        return ResponseEntity.ok(repository.save(recipe));
    }

    @DeleteMapping("/{id}")
    @Transactional
    public ResponseEntity<?> deleteRecipe(
            @PathVariable Long id,
            @AuthenticationPrincipal AuthenticatedUser authUser) {
        var opt = repository.findById(id);
        if (opt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        TrimRecipeEntity recipe = opt.get();
        if (!isOwnerOrAdmin(recipe, authUser)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("error", "FORBIDDEN", "message", "Only the recipe owner can delete this recipe"));
        }
        repository.delete(recipe);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{id}/versions")
    public ResponseEntity<List<RecipeVersionDto>> getRecipeVersions(@PathVariable Long id) {
        if (!repository.existsById(id)) {
            return ResponseEntity.notFound().build();
        }
        List<RecipeVersionDto> versions = versionRepository.findByRecipeIdOrderByVersionNumberDesc(id)
                .stream()
                .map(v -> new RecipeVersionDto(
                        v.getId(),
                        v.getRecipeId(),
                        v.getVersionNumber(),
                        v.getSeries(),
                        v.getDescription(),
                        v.getEpisodeCount(),
                        v.getChangeNote(),
                        v.getEditedByUserId(),
                        v.getCreatedAt()
                ))
                .toList();
        return ResponseEntity.ok(versions);
    }

    @PostMapping("/merge")
    @Transactional
    public ResponseEntity<?> mergeRecipes(
            @Valid @RequestBody MergeRecipesRequest request,
            @AuthenticationPrincipal AuthenticatedUser authUser) {
        if (authUser == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "UNAUTHORIZED", "message", "Authentication required"));
        }

        Set<Long> distinctIds = new LinkedHashSet<>();
        for (Long id : request.getSourceRecipeIds()) {
            if (id != null) {
                distinctIds.add(id);
            }
        }
        if (distinctIds.size() < 2) {
            return ResponseEntity.badRequest()
                    .body(Map.of("error", "VALIDATION_FAILED", "message", "At least 2 distinct recipes are required to merge"));
        }

        Map<Integer, EpisodeTrimEntity> mergedByEpisode = new TreeMap<>();
        List<Long> missingIds = new ArrayList<>();

        for (Long sourceId : distinctIds) {
            var opt = repository.findById(sourceId);
            if (opt.isEmpty()) {
                missingIds.add(sourceId);
                continue;
            }
            TrimRecipeEntity srcRecipe = opt.get();
            if (!isOwnerOrAdmin(srcRecipe, authUser)) {
                return ResponseEntity.status(HttpStatus.FORBIDDEN)
                        .body(Map.of("error", "FORBIDDEN", "message", "You can only merge your own recipes"));
            }
            for (EpisodeTrimEntity srcEp : srcRecipe.getEpisodes()) {
                if (srcEp.getEpisode() == null) {
                    continue;
                }
                mergedByEpisode.putIfAbsent(srcEp.getEpisode(), copyEpisode(srcEp));
                if (mergedByEpisode.size() > 5000) {
                    return ResponseEntity.badRequest()
                            .body(Map.of("error", "TOO_MANY_EPISODES", "message", "Merged recipe cannot exceed 5000 episodes"));
                }
            }
        }

        if (!missingIds.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body(Map.of("error", "SOURCE_NOT_FOUND", "missingRecipeIds", missingIds));
        }
        if (mergedByEpisode.isEmpty()) {
            return ResponseEntity.badRequest()
                    .body(Map.of("error", "EMPTY_MERGE", "message", "Source recipes contain no episodes to merge"));
        }

        TrimRecipeEntity merged = new TrimRecipeEntity();
        merged.setVersion(1);
        merged.setSeries(request.getSeries().trim());
        merged.setDescription(request.getDescription());
        String contributor = (authUser.displayName() != null && !authUser.displayName().isBlank())
                ? authUser.displayName().trim() : "Anonymous";
        merged.setContributor(contributor);
        merged.setOwnerUserId(authUser.id());
        merged.setUpdatedAt(LocalDateTime.now());

        List<EpisodeTrimEntity> episodes = new ArrayList<>(mergedByEpisode.values());
        episodes.sort(Comparator.comparing(EpisodeTrimEntity::getEpisode));
        merged.setEpisodes(episodes);
        merged.setEpisodeCount(episodes.size());

        return ResponseEntity.status(HttpStatus.CREATED).body(repository.save(merged));
    }

    // ── Community Endpoints ────────────────────────────────────────────────────

    @PostMapping("/{id}/download")
    public ResponseEntity<Map<String, Object>> incrementDownload(
            @PathVariable Long id,
            @AuthenticationPrincipal AuthenticatedUser authUser,
            HttpServletRequest request) {
        return repository.findById(id).map(recipe -> {
            boolean isOwner = authUser != null
                    && recipe.getOwnerUserId() != null
                    && authUser.id().equals(recipe.getOwnerUserId());
            if (isOwner) {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("downloadCount", recipe.getDownloadCount());
                body.put("counted", false);
                return ResponseEntity.ok(body);
            }

            long now = System.currentTimeMillis();
            if (downloadDedupCache.size() >= MAX_DEDUP_ENTRIES) {
                downloadDedupCache.entrySet().removeIf(e -> now - e.getValue() >= DOWNLOAD_DEDUP_WINDOW_MS);
                if (downloadDedupCache.size() >= MAX_DEDUP_ENTRIES) {
                    downloadDedupCache.clear();
                }
            }

            String dedupKey = resolveDownloadKey(id, authUser, request);
            Long lastSeen = downloadDedupCache.get(dedupKey);
            if (lastSeen != null && (now - lastSeen) < DOWNLOAD_DEDUP_WINDOW_MS) {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("downloadCount", recipe.getDownloadCount());
                body.put("counted", false);
                return ResponseEntity.ok(body);
            }

            downloadDedupCache.put(dedupKey, now);
            recipe.setDownloadCount(recipe.getDownloadCount() + 1);
            repository.save(recipe);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("downloadCount", recipe.getDownloadCount());
            body.put("counted", true);
            return ResponseEntity.ok(body);
        }).orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/{id}/rate")
    @Transactional
    public ResponseEntity<?> rateRecipe(
            @PathVariable Long id,
            @RequestParam int score,
            @AuthenticationPrincipal AuthenticatedUser authUser) {
        if (authUser == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "UNAUTHORIZED", "message", "Authentication required"));
        }
        if (score < 1 || score > 5) {
            return ResponseEntity.badRequest().build();
        }
        return repository.findById(id).map(recipe -> {
            Optional<RecipeRatingEntity> existingOpt = ratingRepository.findByRecipeIdAndUserId(id, authUser.id());
            if (existingOpt.isPresent()) {
                RecipeRatingEntity existing = existingOpt.get();
                double delta = score - existing.getScore();
                recipe.setRatingSum(Math.max(0.0, recipe.getRatingSum() + delta));
                existing.setScore(score);
                existing.setUpdatedAt(LocalDateTime.now());
                ratingRepository.save(existing);
            } else {
                RecipeRatingEntity created = new RecipeRatingEntity();
                created.setRecipeId(id);
                created.setUserId(authUser.id());
                created.setScore(score);
                created.setUpdatedAt(LocalDateTime.now());
                ratingRepository.save(created);
                recipe.setRatingSum(recipe.getRatingSum() + score);
                recipe.setRatingCount(recipe.getRatingCount() + 1);
            }
            repository.save(recipe);
            double avg = recipe.getRatingCount() > 0 ? recipe.getRatingSum() / recipe.getRatingCount() : 0.0;
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("averageRating", Math.round(avg * 10.0) / 10.0);
            body.put("ratingCount", recipe.getRatingCount());
            body.put("userScore", score);
            return ResponseEntity.ok(body);
        }).orElse(ResponseEntity.notFound().build());
    }

    @PostMapping("/{id}/report")
    @Transactional
    public ResponseEntity<?> reportRecipe(
            @PathVariable Long id,
            @AuthenticationPrincipal AuthenticatedUser authUser) {
        if (authUser == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("error", "UNAUTHORIZED", "message", "Authentication required"));
        }
        Optional<TrimRecipeEntity> recipeOpt = repository.findById(id);
        if (recipeOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        if (reportRepository.existsByRecipeIdAndUserId(id, authUser.id())) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .body(Map.of("error", "ALREADY_REPORTED", "message", "You have already reported this recipe"));
        }
        RecipeReportEntity report = new RecipeReportEntity();
        report.setRecipeId(id);
        report.setUserId(authUser.id());
        reportRepository.save(report);

        TrimRecipeEntity recipe = recipeOpt.get();
        recipe.setReportCount(recipe.getReportCount() + 1);
        repository.save(recipe);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("reportCount", recipe.getReportCount());
        return ResponseEntity.ok(body);
    }

    private String resolveDownloadKey(Long recipeId, AuthenticatedUser authUser, HttpServletRequest request) {
        if (authUser != null) {
            return "u:" + authUser.id() + ":" + recipeId;
        }
        String ip = (request != null && request.getRemoteAddr() != null) ? request.getRemoteAddr() : "unknown";
        return "ip:" + ip + ":" + recipeId;
    }

    @GetMapping("/popular")
    public List<TrimRecipeEntity> getPopularRecipes() {
        Map<Long, TrimRecipeEntity> seen = new LinkedHashMap<>();
        repository.findTop20ByOrderByDownloadCountDesc().forEach(r -> seen.put(r.getId(), r));
        repository.findTopRated(PageRequest.of(0, 50)).forEach(r -> seen.putIfAbsent(r.getId(), r));
        return new ArrayList<>(seen.values());
    }

    private boolean isOwnerOrAdmin(TrimRecipeEntity recipe, AuthenticatedUser user) {
        if (user == null) {
            return false;
        }
        if ("ADMIN".equalsIgnoreCase(user.role())) {
            return true;
        }
        return recipe.getOwnerUserId() != null && recipe.getOwnerUserId().equals(user.id());
    }

    private List<EpisodeTrimEntity> toEpisodeEntities(List<EpisodeTrimDto> dtos) {
        List<EpisodeTrimEntity> episodes = new ArrayList<>();
        for (EpisodeTrimDto dto : dtos) {
            EpisodeTrimEntity ep = new EpisodeTrimEntity();
            ep.setEpisode(dto.getEpisode());
            ep.setTitle(dto.getTitle());
            ep.setDuration(dto.getDuration());
            ep.setIntroStart(dto.getIntroStart());
            ep.setIntroEnd(dto.getIntroEnd());
            ep.setOutroStart(dto.getOutroStart());
            ep.setOutroEnd(dto.getOutroEnd());
            if (dto.getSkipSegments() != null && !dto.getSkipSegments().isEmpty()) {
                ep.setSkipSegmentsJson(objectMapper.writeValueAsString(dto.getSkipSegments()));
            }
            episodes.add(ep);
        }
        return episodes;
    }

    private EpisodeTrimEntity copyEpisode(EpisodeTrimEntity src) {
        EpisodeTrimEntity ep = new EpisodeTrimEntity();
        ep.setEpisode(src.getEpisode());
        ep.setTitle(src.getTitle());
        ep.setDuration(src.getDuration());
        ep.setIntroStart(src.getIntroStart());
        ep.setIntroEnd(src.getIntroEnd());
        ep.setOutroStart(src.getOutroStart());
        ep.setOutroEnd(src.getOutroEnd());
        ep.setSkipSegmentsJson(src.getSkipSegmentsJson());
        return ep;
    }
}
