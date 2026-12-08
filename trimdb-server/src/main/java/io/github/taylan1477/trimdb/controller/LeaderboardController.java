package io.github.taylan1477.trimdb.controller;

import io.github.taylan1477.trimdb.dto.LeaderboardEntryDto;
import io.github.taylan1477.trimdb.entity.UserEntity;
import io.github.taylan1477.trimdb.repository.TelemetryEventRepository;
import io.github.taylan1477.trimdb.repository.TrimRecipeRepository;
import io.github.taylan1477.trimdb.repository.UserRepository;
import io.github.taylan1477.trimdb.service.RankCalculator;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/leaderboard")
public class LeaderboardController {

    private final TrimRecipeRepository recipeRepository;
    private final TelemetryEventRepository telemetryRepository;
    private final UserRepository userRepository;

    public LeaderboardController(
            TrimRecipeRepository recipeRepository,
            TelemetryEventRepository telemetryRepository,
            UserRepository userRepository) {
        this.recipeRepository = recipeRepository;
        this.telemetryRepository = telemetryRepository;
        this.userRepository = userRepository;
    }

    @GetMapping("/creators")
    public List<LeaderboardEntryDto> topCreators(@RequestParam(defaultValue = "20") int limit) {
        int clamped = Math.max(1, Math.min(limit, 50));
        List<Object[]> rows = recipeRepository.findCreatorStats();
        return buildEntries(rows, clamped, true);
    }

    @GetMapping("/trimmers")
    public List<LeaderboardEntryDto> topTrimmers(@RequestParam(defaultValue = "20") int limit) {
        int clamped = Math.max(1, Math.min(limit, 50));
        List<Object[]> rows = telemetryRepository.findTrimmerStats();
        return buildEntries(rows, clamped, false);
    }

    private List<LeaderboardEntryDto> buildEntries(List<Object[]> rows, int limit, boolean creatorsMode) {
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        List<Object[]> topRows = rows.stream().limit(limit).toList();
        List<Long> userIds = topRows.stream()
                .map(r -> ((Number) r[0]).longValue())
                .toList();

        Map<Long, UserEntity> usersById = userRepository.findAllById(userIds).stream()
                .collect(Collectors.toMap(UserEntity::getId, Function.identity(), (a, b) -> a, HashMap::new));

        List<LeaderboardEntryDto> entries = new ArrayList<>();
        int pos = 1;
        for (Object[] row : topRows) {
            Long userId = ((Number) row[0]).longValue();
            UserEntity user = usersById.get(userId);
            if (user == null) {
                continue;
            }
            long primary = ((Number) row[1]).longValue();
            double secondary = ((Number) row[2]).doubleValue();

            long score = creatorsMode
                    ? RankCalculator.computeScore(primary, (long) secondary, 0L, 0.0)
                    : RankCalculator.computeScore(0L, 0L, primary, secondary);
            String rank = RankCalculator.determineRank(score);

            entries.add(new LeaderboardEntryDto(
                    pos++,
                    user.getId(),
                    user.getDisplayName(),
                    user.getAvatarUrl(),
                    rank,
                    score,
                    primary,
                    Math.round(secondary * 10.0) / 10.0
            ));
        }
        return entries;
    }
}
