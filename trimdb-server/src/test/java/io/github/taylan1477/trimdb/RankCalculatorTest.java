package io.github.taylan1477.trimdb;

import io.github.taylan1477.trimdb.service.RankCalculator;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RankCalculatorTest {

    @Test
    void computesScoreAndDeterminesExpectedRankTiers() {
        long noviceScore = RankCalculator.computeScore(1, 2, 10, 600.0);
        // 50 + 20 + 20 + 10 = 100 -> Episode Hunter
        assertEquals(100L, noviceScore);
        assertEquals("Episode Hunter", RankCalculator.determineRank(noviceScore));
        assertEquals("Novice Cutter", RankCalculator.determineRank(99L));
        assertEquals("Series Curator", RankCalculator.determineRank(500L));
        assertEquals("Archive Master", RankCalculator.determineRank(1500L));
        assertEquals("TrimDB Legend", RankCalculator.determineRank(5000L));
    }
}
