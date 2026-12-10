package com.tvdroid17;

import static org.junit.Assert.assertEquals;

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
}
