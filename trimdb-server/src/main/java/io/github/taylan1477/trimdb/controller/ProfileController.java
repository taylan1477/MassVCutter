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
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@RestController
@RequestMapping("/api/users")
public class ProfileController {

    private static final int MAX_AVATAR_UPLOAD_BYTES = 262_144; // 256 KB
    private static final int MAX_IMAGE_DIMENSION = 4096;
    private static final int TARGET_AVATAR_SIZE = 128;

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
        if (user.getAvatarUrl() == null || user.getAvatarUrl().isBlank()) {
            user.setAvatarData(null);
            user.setAvatarContentType(null);
        }
        UserEntity saved = userRepository.save(user);

        return ResponseEntity.ok(new UserProfileDto(
                saved.getId(),
                saved.getEmail(),
                saved.getDisplayName(),
                saved.getAvatarUrl(),
                saved.getRole()
        ));
    }

    @PostMapping(
            value = "/me/avatar",
            consumes = {MediaType.IMAGE_PNG_VALUE, MediaType.IMAGE_JPEG_VALUE, MediaType.APPLICATION_OCTET_STREAM_VALUE}
    )
    public ResponseEntity<?> uploadMyAvatar(
            @RequestBody(required = false) byte[] rawImage,
            @AuthenticationPrincipal AuthenticatedUser authUser) {
        if (authUser == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        if (rawImage == null || rawImage.length == 0) {
            return ResponseEntity.badRequest()
                    .body(Map.of("error", "INVALID_IMAGE", "message", "Empty image payload"));
        }
        if (rawImage.length > MAX_AVATAR_UPLOAD_BYTES) {
            return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE)
                    .body(Map.of("error", "IMAGE_TOO_LARGE", "message", "Avatar image must be <= 256 KB"));
        }
        var userOpt = userRepository.findById(authUser.id());
        if (userOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        byte[] cleanPng;
        try {
            cleanPng = sanitizeAndResizeToPng(rawImage);
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest()
                    .body(Map.of("error", "INVALID_IMAGE", "message", ex.getMessage()));
        } catch (IOException ex) {
            return ResponseEntity.badRequest()
                    .body(Map.of("error", "INVALID_IMAGE", "message", "Could not decode image"));
        }

        UserEntity user = userOpt.get();
        user.setAvatarData(cleanPng);
        user.setAvatarContentType(MediaType.IMAGE_PNG_VALUE);
        user.setAvatarUrl("/api/users/" + user.getId() + "/avatar?v=" + System.currentTimeMillis());
        UserEntity saved = userRepository.save(user);

        return ResponseEntity.ok(new UserProfileDto(
                saved.getId(),
                saved.getEmail(),
                saved.getDisplayName(),
                saved.getAvatarUrl(),
                saved.getRole()
        ));
    }

    @DeleteMapping("/me/avatar")
    public ResponseEntity<UserProfileDto> deleteMyAvatar(@AuthenticationPrincipal AuthenticatedUser authUser) {
        if (authUser == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        var userOpt = userRepository.findById(authUser.id());
        if (userOpt.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        UserEntity user = userOpt.get();
        user.setAvatarData(null);
        user.setAvatarContentType(null);
        user.setAvatarUrl(null);
        UserEntity saved = userRepository.save(user);

        return ResponseEntity.ok(new UserProfileDto(
                saved.getId(),
                saved.getEmail(),
                saved.getDisplayName(),
                saved.getAvatarUrl(),
                saved.getRole()
        ));
    }

    @GetMapping("/{id}/avatar")
    public ResponseEntity<byte[]> getUserAvatar(@PathVariable Long id) {
        var userOpt = userRepository.findById(id);
        if (userOpt.isEmpty() || userOpt.get().getAvatarData() == null || userOpt.get().getAvatarData().length == 0) {
            return ResponseEntity.notFound().build();
        }
        UserEntity user = userOpt.get();
        MediaType mediaType = (user.getAvatarContentType() != null && !user.getAvatarContentType().isBlank())
                ? MediaType.parseMediaType(user.getAvatarContentType())
                : MediaType.IMAGE_PNG;

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(mediaType);
        headers.setCacheControl(CacheControl.maxAge(1, TimeUnit.DAYS).cachePublic());
        headers.add("X-Content-Type-Options", "nosniff");
        return new ResponseEntity<>(user.getAvatarData(), headers, HttpStatus.OK);
    }

    private static byte[] sanitizeAndResizeToPng(byte[] rawBytes) throws IOException {
        BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(rawBytes));
        if (decoded == null || decoded.getWidth() <= 0 || decoded.getHeight() <= 0) {
            throw new IllegalArgumentException("Unsupported or corrupted image file");
        }
        if (decoded.getWidth() > MAX_IMAGE_DIMENSION || decoded.getHeight() > MAX_IMAGE_DIMENSION) {
            throw new IllegalArgumentException("Image dimensions must be <= 4096x4096");
        }

        int srcSize = Math.min(decoded.getWidth(), decoded.getHeight());
        int srcX = (decoded.getWidth() - srcSize) / 2;
        int srcY = (decoded.getHeight() - srcSize) / 2;

        BufferedImage output = new BufferedImage(TARGET_AVATAR_SIZE, TARGET_AVATAR_SIZE, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = output.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.drawImage(
                    decoded,
                    0, 0, TARGET_AVATAR_SIZE, TARGET_AVATAR_SIZE,
                    srcX, srcY, srcX + srcSize, srcY + srcSize,
                    null
            );
        } finally {
            g.dispose();
        }

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        if (!ImageIO.write(output, "png", baos)) {
            throw new IOException("PNG encoder unavailable");
        }
        return baos.toByteArray();
    }
}
