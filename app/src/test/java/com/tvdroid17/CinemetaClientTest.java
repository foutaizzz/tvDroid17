package com.tvdroid17;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.IOException;
import java.util.List;
import org.junit.Test;

/** Pure helpers extracted from the artwork client: catalogue parsing, decode sizing and center crop. */
public class CinemetaClientTest {
    @Test public void parsesCatalogueWithFrenchGenresJoinedAndDeduped() throws Exception {
        // The genre scan is capped on the raw list before de-duplication.
        String json = "{\"metas\":[{\"id\":\"tt1\",\"name\":\"Title\",\"background\":\"https://img/bg.jpg\","
                + "\"logo\":\"https://img/logo.png\",\"description\":\"Résumé\","
                + "\"genres\":[\"Action & Adventure\",\"Comedy\",\"Comedy\",\"Horror\",\"Drama\"]}]}";
        List<ArtworkPolicy.Item> items = CinemetaClient.parseCatalogue("movie", json);
        assertEquals(1, items.size());
        ArtworkPolicy.Item item = items.get(0);
        assertEquals("movie", item.type);
        assertEquals("tt1", item.id);
        assertEquals("Title", item.title);
        assertEquals("Résumé", item.description);
        // French, de-duplicated, capped at four, joined with the middle dot separator.
        assertEquals("Action et aventure · Comédie · Horreur", item.genres);
    }

    @Test public void missingGenresYieldAnEmptyGenreLabel() throws Exception {
        String json = "{\"metas\":[{\"id\":\"tt2\",\"name\":\"Show\",\"background\":\"https://img/bg.jpg\"}]}";
        List<ArtworkPolicy.Item> items = CinemetaClient.parseCatalogue("series", json);
        assertEquals(1, items.size());
        assertEquals("", items.get(0).genres);
    }

    @Test public void missingOrInvalidMetasYieldAnEmptyList() throws Exception {
        assertTrue(CinemetaClient.parseCatalogue("movie", "{}").isEmpty());
        assertTrue(CinemetaClient.parseCatalogue("movie", "{\"metas\":null}").isEmpty());
        assertTrue(CinemetaClient.parseCatalogue("movie", "{\"metas\":5}").isEmpty());
    }

    @Test public void invalidJsonIsReportedAsAnIoFailure() {
        try {
            CinemetaClient.parseCatalogue("movie", "not json");
            fail("An unreadable catalogue must surface as IOException");
        } catch (IOException expected) {
            assertEquals("Invalid catalogue", expected.getMessage());
        }
    }

    @Test public void nonObjectEntriesAreSkipped() throws Exception {
        String json = "{\"metas\":[null,5,\"text\","
                + "{\"id\":\"tt3\",\"name\":\"Keep\",\"background\":\"https://img/b.jpg\"}]}";
        List<ArtworkPolicy.Item> items = CinemetaClient.parseCatalogue("movie", json);
        assertEquals(1, items.size());
        assertEquals("tt3", items.get(0).id);
    }

    @Test public void inSampleSizeKeepsSourcesUnderTheLimitUnsampled() {
        // Headroom is one third above the target: 2560x1440 stays untouched for 1920x1080.
        assertEquals(1, CinemetaClient.computeInSampleSize(1920, 1080, 1920, 1080));
        assertEquals(1, CinemetaClient.computeInSampleSize(2560, 1440, 1920, 1080));
        // 3840x2160 into 1920x1080: one halving lands on exactly 1920 px.
        assertEquals(2, CinemetaClient.computeInSampleSize(3840, 2160, 1920, 1080));
        // 7680x4320 (8K): two halvings.
        assertEquals(4, CinemetaClient.computeInSampleSize(7680, 4320, 1920, 1080));
    }

    @Test public void centerCropTargetFillsExactlyAndCutsTheOverflow() {
        // Same size: identity.
        float[] exact = CinemetaClient.centerCropTarget(1920, 1080, 1920, 1080);
        assertEquals(0f, exact[0], 0.001f);
        assertEquals(0f, exact[1], 0.001f);
        assertEquals(1920f, exact[2], 0.001f);
        assertEquals(1080f, exact[3], 0.001f);
        // Ultra-wide source into 16:9: vertical edges pinned, horizontal overflow centered.
        float[] wide = CinemetaClient.centerCropTarget(3840, 1080, 1920, 1080);
        assertEquals(0f, wide[1], 0.001f);
        assertEquals(1080f, wide[3], 0.001f);
        assertTrue(wide[0] < 0f && wide[2] > 1920f);
        // Tall source into 16:9: horizontal edges pinned, vertical overflow centered.
        float[] tall = CinemetaClient.centerCropTarget(1080, 1920, 1920, 1080);
        assertEquals(0f, tall[0], 0.001f);
        assertEquals(1920f, tall[2], 0.001f);
        assertTrue(tall[1] < 0f && tall[3] > 1080f);
    }
}
