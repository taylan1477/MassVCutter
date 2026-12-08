package io.github.taylan1477.trimdb.controller;

import io.github.taylan1477.trimdb.dto.CommentDto;
import io.github.taylan1477.trimdb.dto.CreateCommentRequest;
import io.github.taylan1477.trimdb.entity.RecipeCommentEntity;
import io.github.taylan1477.trimdb.repository.RecipeCommentRepository;
import io.github.taylan1477.trimdb.repository.TrimRecipeRepository;
import io.github.taylan1477.trimdb.security.AuthenticatedUser;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/recipes/{recipeId}/comments")
public class CommentController {

    private final RecipeCommentRepository commentRepository;
    private final TrimRecipeRepository recipeRepository;

    public CommentController(
            RecipeCommentRepository commentRepository,
            TrimRecipeRepository recipeRepository) {
        this.commentRepository = commentRepository;
        this.recipeRepository = recipeRepository;
    }

    @GetMapping
    public ResponseEntity<List<CommentDto>> listComments(@PathVariable Long recipeId) {
        if (!recipeRepository.existsById(recipeId)) {
            return ResponseEntity.notFound().build();
        }
        List<CommentDto> comments = commentRepository.findByRecipeIdOrderByCreatedAtDesc(recipeId)
                .stream()
                .map(this::toDto)
                .toList();
        return ResponseEntity.ok(comments);
    }

    @PostMapping
    public ResponseEntity<CommentDto> addComment(
            @PathVariable Long recipeId,
            @Valid @RequestBody CreateCommentRequest request,
            @AuthenticationPrincipal AuthenticatedUser authUser) {
        if (authUser == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        if (!recipeRepository.existsById(recipeId)) {
            return ResponseEntity.notFound().build();
        }

        RecipeCommentEntity entity = new RecipeCommentEntity();
        entity.setRecipeId(recipeId);
        entity.setUserId(authUser.id());
        entity.setAuthorName(authUser.displayName());
        entity.setBody(request.getBody().trim());

        RecipeCommentEntity saved = commentRepository.save(entity);
        return ResponseEntity.status(HttpStatus.CREATED).body(toDto(saved));
    }

    @DeleteMapping("/{commentId}")
    public ResponseEntity<?> deleteComment(
            @PathVariable Long recipeId,
            @PathVariable Long commentId,
            @AuthenticationPrincipal AuthenticatedUser authUser) {
        if (authUser == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        var opt = commentRepository.findById(commentId);
        if (opt.isEmpty() || !opt.get().getRecipeId().equals(recipeId)) {
            return ResponseEntity.notFound().build();
        }
        RecipeCommentEntity comment = opt.get();
        boolean isOwnerOrAdmin = comment.getUserId().equals(authUser.id())
                || "ADMIN".equalsIgnoreCase(authUser.role());
        if (!isOwnerOrAdmin) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .body(Map.of("error", "FORBIDDEN", "message", "You can only delete your own comments"));
        }
        commentRepository.delete(comment);
        return ResponseEntity.noContent().build();
    }

    private CommentDto toDto(RecipeCommentEntity e) {
        return new CommentDto(e.getId(), e.getRecipeId(), e.getUserId(), e.getAuthorName(), e.getBody(), e.getCreatedAt());
    }
}
