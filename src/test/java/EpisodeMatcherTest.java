import io.github.taylan1477.massvideocutter.core.trimdb.EpisodeMatcher;
import io.github.taylan1477.massvideocutter.model.EpisodeTrim;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class EpisodeMatcherTest {

    @Test
    void extractEpisodeNumberIgnoresResolutionSeriesTokensAndOrdinals() {
        assertEquals(12, EpisodeMatcher.extractEpisodeNumber(
                "[SubsPlease] Mob Psycho 100 3rd Season - 12 (1080p).mkv",
                "Mob Psycho 100"
        ));
        assertEquals(5, EpisodeMatcher.extractEpisodeNumber(
                "Attack.on.Titan.S04E05.720p.mkv",
                "Attack on Titan"
        ));
    }

    @Test
    void matchSelectsCorrectEpisodeAndRejectsLargeDurationMismatch() {
        EpisodeTrim ep1 = new EpisodeTrim(1, 1430.0);
        EpisodeTrim ep2 = new EpisodeTrim(2, 1430.0);

        EpisodeMatcher matcher = new EpisodeMatcher();

        Optional<EpisodeTrim> matched = matcher.match(
                new File("Show - Ep 02 [1080p].mkv"),
                1431.0,
                List.of(ep1, ep2),
                "Show"
        );
        assertTrue(matched.isPresent());
        assertEquals(2, matched.get().getEp());

        // > 60s duration mismatch should be skipped
        Optional<EpisodeTrim> rejected = matcher.match(
                new File("Show - Ep 02 [1080p].mkv"),
                900.0,
                List.of(ep1, ep2),
                "Show"
        );
        assertTrue(rejected.isEmpty());
    }
}
