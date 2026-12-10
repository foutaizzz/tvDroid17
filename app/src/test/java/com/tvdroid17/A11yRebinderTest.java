package com.tvdroid17;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class A11yRebinderTest {
    private static final String TVDROID = "com.tvdroid17/com.tvdroid17.SourceKeyService";

    @Test public void addsTheServiceToAnEmptySetting() {
        assertEquals(TVDROID, A11yRebinder.withService(null, TVDROID));
        assertEquals(TVDROID, A11yRebinder.withService("", TVDROID));
    }

    @Test public void preservesOtherAccessibilityServices() {
        String existing = "com.example/.TalkBack:org.example/.GestureService";
        assertEquals(existing + ":" + TVDROID, A11yRebinder.withService(existing, TVDROID));
    }

    @Test public void shortAndFullComponentNamesAreDeduplicated() {
        String shortName = "com.tvdroid17/.SourceKeyService";
        assertEquals(TVDROID, A11yRebinder.withService(shortName, TVDROID));
        String existing = "com.example/.TalkBack:" + shortName;
        assertEquals("com.example/.TalkBack:" + TVDROID, A11yRebinder.withService(existing, TVDROID));
    }

    @Test public void doesNotDuplicateOurService() {
        String existing = "com.example/.TalkBack:" + TVDROID;
        assertEquals(existing, A11yRebinder.withService(existing, TVDROID));
        assertEquals(existing, A11yRebinder.withService(existing + ":" + TVDROID, TVDROID));
    }
}
