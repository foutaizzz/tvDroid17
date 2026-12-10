package com.tvdroid17;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.junit.Test;

public class AppAdapterTest {
    @Test public void processedInvalidationIsConsumed() {
        Set<String> changed = new HashSet<>();
        changed.add("app.one");
        Map<String, Integer> versions = new HashMap<>();
        versions.put("app.one", 2);
        AppAdapter.consumeProcessedChanges(changed, versions, Map.of("app.one", 2));
        assertTrue(changed.isEmpty());
    }

    @Test public void newerInvalidationOfTheSamePackageIsPreserved() {
        Set<String> changed = new HashSet<>();
        changed.add("app.one");
        Map<String, Integer> versions = new HashMap<>();
        versions.put("app.one", 3);
        AppAdapter.consumeProcessedChanges(changed, versions, Map.of("app.one", 2));
        assertTrue(changed.contains("app.one"));
    }

    @Test public void invalidationOfAnotherPackageIsPreserved() {
        Set<String> changed = new HashSet<>();
        changed.add("app.one");
        changed.add("app.two");
        Map<String, Integer> versions = new HashMap<>();
        versions.put("app.one", 1);
        versions.put("app.two", 1);
        AppAdapter.consumeProcessedChanges(changed, versions, Map.of("app.one", 1));
        assertFalse(changed.contains("app.one"));
        assertTrue(changed.contains("app.two"));
    }
}
