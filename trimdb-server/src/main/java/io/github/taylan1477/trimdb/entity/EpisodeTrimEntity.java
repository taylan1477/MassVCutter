package io.github.taylan1477.trimdb.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.github.taylan1477.trimdb.dto.SkipSegmentDto;
import jakarta.persistence.*;
import lombok.Data;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

@Data
@Entity
@Table(name = "episode_trims")
public class EpisodeTrimEntity {

    private static final ObjectMapper SEGMENT_MAPPER = new ObjectMapper();

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @JsonProperty("ep")
    private Integer episode;
    private String title;
    private Double duration;

    private Double introStart;
    private Double introEnd;

    private Double outroStart;
    private Double outroEnd;

    @JsonIgnore
    @Column(name = "skip_segments_json", columnDefinition = "text")
    private String skipSegmentsJson;

    @Transient
    @JsonProperty("skipSegments")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public List<SkipSegmentDto> getSkipSegments() {
        if (skipSegmentsJson == null || skipSegmentsJson.isBlank()) {
            return null;
        }
        try {
            return SEGMENT_MAPPER.readValue(skipSegmentsJson, new TypeReference<List<SkipSegmentDto>>() {});
        } catch (Exception e) {
            return null;
        }
    }
}
