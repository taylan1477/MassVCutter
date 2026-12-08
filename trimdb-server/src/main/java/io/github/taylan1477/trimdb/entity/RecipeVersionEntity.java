package io.github.taylan1477.trimdb.entity;

import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

@Data
@Entity
@Table(name = "recipe_versions")
public class RecipeVersionEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "recipe_id", nullable = false)
    private Long recipeId;

    @Column(name = "version_number", nullable = false)
    private Integer versionNumber;

    @Column(nullable = false, length = 255)
    private String series;

    @Column(length = 1000)
    private String description;

    @Column(name = "episode_count", nullable = false)
    private Integer episodeCount;

    @Column(name = "episodes_json", nullable = false, columnDefinition = "text")
    private String episodesJson;

    @Column(name = "edited_by_user_id")
    private Long editedByUserId;

    @Column(name = "change_note", length = 500)
    private String changeNote;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;
}
