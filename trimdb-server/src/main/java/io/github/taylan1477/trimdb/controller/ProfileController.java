package io.github.taylan1477.trimdb.controller;

import io.github.taylan1477.trimdb.dto.PublicProfileDto;
import io.github.taylan1477.trimdb.dto.RecipeSummaryDto;
import io.github.taylan1477.trimdb.dto.UpdateProfileRequest;
import io.github.taylan1477.trimdb.dto.UserProfileDto;
import io.github.taylan1477.trimdb.entity.TrimRecipeEntity;
import io.github.taylan1477.trimdb.entity.UserEntity;
import io.github.taylan1477.trimdb.repository.TelemetryEventRepository;
import io.github.taylan1477.trimdb.repository.TrimRecipeRepository;
import io.github.taylan1477.trimdb.repository.UserRepository;
import io.github.taylan1477.trimdb.security.AuthenticatedUser;
import io.github.taylan1477.trimdb.service.RankCalculator;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/users")
public class ProfileController {

    private final UserRepository userRepository;
    private final TrimRecipeRepository recipeRepository;
    private final TelemetryEventRepository telemetryRepository;

    public ProfileController(
            UserRepository userRepository,
            TrimRecipeRepository recipeRepository,
            TelemetryEventRepository telemetryRepository) {
        this.userRepository = userRepository;
        this.recipeRepository = recipeRepository;
        this.telemetryRepository = telemetryRepository;
    }

    @GetMapping("/{id}")
    public ResponseEntity<PublicProfileDto> getPublicProfile(@PathVariable Long id) {
        var userOpt = userRepository.findById(id);
        if (userOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        UserEntity user = userOpt.get();

        List<TrimRecipeEntity> userRecipes = recipeRepository.findByOwnerUserIdOrderByCreatedDesc(user.getId());
        long totalDownloads = userRecipes.stream().mapToLong(TrimRecipeEntity::getDownloadCount).sum();

        long videosTrimmed = 0L;
        double secondsSaved = 0.0;
        List<Object[]> telemetryRows = telemetryRepository.aggregateByUserId(user.getId());
        if (telemetryRows != null && !telemetryRows.isEmpty() && telemetryRows.get(0) != null) {
            Object[] row = telemetryRows.get(0);
            videosTrimmed = ((Number) row[1]).longValue();
            secondsSaved = ((Number) row[2]).doubleValue();
        }

        long score = RankCalculator.computeScore(userRecipes.size(), totalDownloads, videosTrimmed, secondsSaved);
        String rank = RankCalculator.determineRank(score);

        List<RecipeSummaryDto> summaries = userRecipes.stream()
                .map(r -> new RecipeSummaryDto(
                        r.getId(),
                        r.getSeries(),
                        r.getDescription(),
                        r.getVersion() != null ? r.getVersion() : 1,
                        r.getEpisodeCount(),
                        r.getDownloadCount(),
                        r.getAverageRating(),
                        r.getRatingCount()
                ))
                .toList();

        PublicProfileDto dto = new PublicProfileDto(
                user.getId(),
                user.getDisplayName(),
                user.getAvatarUrl(),
                user.getBio(),
                rank,
                user.getCustomTitle(),
                score,
                userRecipes.size(),
                totalDownloads,
                videosTrimmed,
                Math.round(secondsSaved * 10.0) / 10.0,
                summaries
        );
        return ResponseEntity.ok(dto);
    }

    @PutMapping("/me")
    public ResponseEntity<UserProfileDto> updateMyProfile(
            @Valid @RequestBody UpdateProfileRequest request,
            @AuthenticationPrincipal AuthenticatedUser authUser) {
        if (authUser == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        var userOpt = userRepository.findById(authUser.id());
        if (userOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        UserEntity user = userOpt.get();
        user.setDisplayName(request.getDisplayName().trim());
        user.setBio(request.getBio() != null ? request.getBio().trim() : null);
        user.setAvatarUrl(request.getAvatarUrl() != null && !request.getAvatarUrl().isBlank()
                ? request.getAvatarUrl().trim()
                : null);
        user.setCustomTitle(request.getCustomTitle() != null && !request.getCustomTitle().isBlank()
                ? request.getCustomTitle().trim()
                : null);
        UserEntity saved = userRepository.save(user);

        return ResponseEntity.ok(new UserProfileDto(
                saved.getId(),
                saved.getEmail(),
                saved.getDisplayName(),
                saved.getAvatarUrl(),
                saved.getRole()
        ));
    }
}
