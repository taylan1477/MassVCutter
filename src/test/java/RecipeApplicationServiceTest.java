import io.github.taylan1477.massvideocutter.core.trimdb.RecipeApplicationService;
import io.github.taylan1477.massvideocutter.core.trimdb.TrimStateStore;
import io.github.taylan1477.massvideocutter.model.EpisodeTrim;
import io.github.taylan1477.massvideocutter.model.TrimRecipe;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RecipeApplicationServiceTest {

    @Test
    void applyRecipeMatchesEpisodesAndHandlesMissingIntroOutro() {
        EpisodeTrim ep1 = new EpisodeTrim(1, 1430.0);
        ep1.setIntroStart(0.0);
        ep1.setIntroEnd(90.0);
        ep1.setOutroStart(1340.0);
        ep1.setOutroEnd(1430.0);

        EpisodeTrim ep2 = new EpisodeTrim(2, 1425.0);
        // No intro/outro markers set -> should fall back to 0 and video duration

        TrimRecipe recipe = new TrimRecipe();
        recipe.setSeries("One Piece");
        recipe.setEpisodes(List.of(ep1, ep2));

        File f1 = new File("One Piece - E01 [1080p].mkv");
        File f2 = new File("One Piece - E02 [1080p].mkv");
        File fUnmatched = new File("Bonus_OVA.mkv");

        Map<File, Double> durations = Map.of(
                f1, 1430.5,
                f2, 1425.2,
                fUnmatched, 300.0
        );

        TrimStateStore stateStore = new TrimStateStore();
        RecipeApplicationService service = new RecipeApplicationService();

        RecipeApplicationService.ApplySummary summary = service.applyRecipe(
                recipe,
                List.of(f1, f2, fUnmatched),
                durations::get,
                stateStore
        );

        assertEquals(3, summary.totalFiles());
        assertEquals(2, summary.matchedCount());
        assertTrue(summary.errors().isEmpty());

        assertEquals(90.0, stateStore.get(f1).recommendedTrimStart);
        assertEquals(1340.0, stateStore.get(f1).recommendedTrimEnd);

        assertEquals(0.0, stateStore.get(f2).recommendedTrimStart);
        assertEquals(1425.2, stateStore.get(f2).recommendedTrimEnd);
        assertNull(stateStore.get(fUnmatched));
    }
}
