package com.tvdroid17;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import org.junit.Test;

public class FrenchDescriptionClientTest {
    @Test public void frFrIsPreferredOverOtherFrenchTranslations() {
        String body = "{\"translations\":["
                + "{\"iso_639_1\":\"fr\",\"iso_3166_1\":\"CA\",\"data\":{\"overview\":\"Québec\"}},"
                + "{\"iso_639_1\":\"fr\",\"iso_3166_1\":\"FR\",\"data\":{\"overview\":\"France\"}}]}";
        assertEquals("France", FrenchDescriptionClient.parseFrenchOverview(body, "fallback"));
    }

    @Test public void anotherFrenchTranslationIsUsedWhenFrFrIsMissing() {
        String body = "{\"translations\":[{\"iso_639_1\":\"fr\",\"iso_3166_1\":\"BE\","
                + "\"data\":{\"overview\":\"Belgique\"}}]}";
        assertEquals("Belgique", FrenchDescriptionClient.parseFrenchOverview(body, "fallback"));
    }

    @Test public void missingTranslationKeepsTheOriginalSummary() {
        assertEquals("Original", FrenchDescriptionClient.parseFrenchOverview("{\"translations\":[]}", "Original"));
        assertEquals("Original", FrenchDescriptionClient.parseFrenchOverview("invalid", "Original"));
    }

    private static final long DAY = 24L * 60 * 60 * 1000;

    @Test public void foundSummariesLiveThirtyDays() {
        long savedAt = 1_000_000_000L;
        assertTrue(FrenchDescriptionClient.isFreshEntry(savedAt, "Un résumé", savedAt + 10 * DAY));
        assertTrue(FrenchDescriptionClient.isFreshEntry(savedAt, "Un résumé", savedAt + 30 * DAY - 1));
        assertFalse(FrenchDescriptionClient.isFreshEntry(savedAt, "Un résumé", savedAt + 30 * DAY));
    }

    @Test public void missingSummariesExpireAfterSevenDays() {
        long savedAt = 1_000_000_000L;
        assertTrue(FrenchDescriptionClient.isFreshEntry(savedAt, "", savedAt + 7 * DAY - 1));
        assertFalse(FrenchDescriptionClient.isFreshEntry(savedAt, "", savedAt + 7 * DAY));
        // A null description is treated as missing (negative cache), not as found.
        assertFalse(FrenchDescriptionClient.isFreshEntry(savedAt, null, savedAt + 10 * DAY));
    }

    @Test public void aFutureSavedAtIsNeverFresh() {
        assertFalse(FrenchDescriptionClient.isFreshEntry(2_000_000L, "Résumé", 1_000_000L));
    }

    @Test public void oldestBeyondLimitDropsTheOldestEntries() {
        Map<String, Long> saved = new HashMap<>();
        saved.put("old", 100L);
        saved.put("middle", 200L);
        saved.put("newest", 300L);
        assertEquals(Arrays.asList("old"), FrenchDescriptionClient.oldestBeyondLimit(saved, 2));
        assertTrue(FrenchDescriptionClient.oldestBeyondLimit(saved, 3).isEmpty());
        assertEquals(Arrays.asList("old", "middle"), FrenchDescriptionClient.oldestBeyondLimit(saved, 1));
    }
}
