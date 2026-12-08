package io.github.taylan1477.trimdb.entity;

import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Data
@Entity
@Table(name = "trim_recipes")
public class TrimRecipeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Integer version;

    @Column(nullable = false)
    private String series;

    private String description;

    private String contributor;

    @CreationTimestamp
    private LocalDateTime created;

    @Column(name = "updated_at")
    private LocalDateTime updatedAt;

    @Column(name = "owner_user_id")
    private Long ownerUserId;

    private int episodeCount;

    // Community stats
    private double ratingSum = 0.0;
    private int ratingCount = 0;
    private int downloadCount = 0;
    private int reportCount = 0;

    @OneToMany(cascade = CascadeType.ALL, orphanRemoval = true)
    @JoinColumn(name = "recipe_id")
    private List<EpisodeTrimEntity> episodes = new ArrayList<>();

    @Transient
    public double getAverageRating() {
        if (ratingCount == 0) return 0.0;
        return Math.round((ratingSum / ratingCount) * 10.0) / 10.0;
    }
}
