import io.github.taylan1477.massvideocutter.core.VolumeAnalyzer;
import io.github.taylan1477.massvideocutter.core.trimdb.TrimStateStore;
import io.github.taylan1477.massvideocutter.model.TrimRecipe;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TrimStateStoreTest {

    @Test
    void saveManualTrimNormalizesNonPositiveEndToDuration() {
        TrimStateStore store = new TrimStateStore();
        File f = new File("ep01.mkv");

        store.saveManualTrim(f, 85.0, 0.0, 1420.0);

        VolumeAnalyzer.IntroOutroResult res = store.get(f);
        assertNotNull(res);
        assertEquals(85.0, res.recommendedTrimStart);
        assertEquals(1420.0, res.recommendedTrimEnd);
        assertEquals(1420.0, res.videoDuration);
    }

    @Test
    void renameTransfersStoredTrimState() {
        TrimStateStore store = new TrimStateStore();
        File oldFile = new File("old_ep01.mp4");
        File newFile = new File("new_ep01.mp4");

        store.saveManualTrim(oldFile, 90.0, 1340.0, 1430.0);
        store.rename(oldFile, newFile);

        assertFalse(store.contains(oldFile));
        assertTrue(store.contains(newFile));
        assertEquals(90.0, store.get(newFile).recommendedTrimStart);
    }

    @Test
    void applyToAllPopulatesAllFilesAndPreservesActiveDuration() {
        TrimStateStore store = new TrimStateStore();
        File f1 = new File("ep01.mp4");
        File f2 = new File("ep02.mp4");

        int count = store.applyToAll(List.of(f1, f2), 88.0, 1320.0, f1, 1425.0);

        assertEquals(2, count);
        assertEquals(1425.0, store.get(f1).videoDuration);
        assertEquals(0.0, store.get(f2).videoDuration);
        assertEquals(88.0, store.get(f2).recommendedTrimStart);
        assertEquals(1320.0, store.get(f2).recommendedTrimEnd);
    }

    @Test
    void buildSingleRecipeExtractsEpisodeAndBounds() {
        TrimStateStore store = new TrimStateStore();
        File file = new File("[SubsPlease] One Piece - 1085 (1080p).mkv");

        TrimRecipe recipe = store.buildSingleRecipe(file, 92.5, 0.0, 1430.0);

        assertEquals("Single Export", recipe.getSeries());
        assertEquals(1, recipe.getEpisodes().size());
        assertEquals(1085, recipe.getEpisodes().get(0).getEp());
        assertEquals(92.5, recipe.getEpisodes().get(0).getIntroEnd());
        assertEquals(1430.0, recipe.getEpisodes().get(0).getOutroStart());
        assertEquals(1430.0, recipe.getEpisodes().get(0).getOutroEnd());
    }
}
