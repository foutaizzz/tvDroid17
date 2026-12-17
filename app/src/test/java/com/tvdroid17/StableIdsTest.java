package com.tvdroid17;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import java.util.HashSet;
import java.util.Set;
import org.junit.Test;

public class StableIdsTest {
    @Test public void theSameKeyAlwaysGetsTheSameId() {
        StableIds ids = new StableIds();
        long id = ids.idFor("com.example/.MainActivity");
        ids.idFor("com.other/.MainActivity");
        assertEquals(id, ids.idFor("com.example/.MainActivity"));
    }

    @Test public void differentKeysNeverShareAnId() {
        StableIds ids = new StableIds();
        Set<Long> seen = new HashSet<>();
        for (int i = 0; i < 5000; i++) {
            String key = "com.app" + i + "/.Activity" + (i % 7);
            assertTrue(seen.add(ids.idFor(key)));
        }
    }

    @Test public void stringHashCollisionsNoLongerCollide() {
        // "Aa" and "BB" have the same String.hashCode(), the old id scheme's failure mode.
        assertEquals("Aa".hashCode(), "BB".hashCode());
        StableIds ids = new StableIds();
        assertNotEquals(ids.idFor("Aa"), ids.idFor("BB"));
    }

    @Test public void instancesAreIndependent() {
        StableIds first = new StableIds();
        StableIds second = new StableIds();
        assertEquals(first.idFor("a"), second.idFor("a"));
        first.idFor("b");
        assertEquals(second.idFor("a"), second.idFor("a"));
    }
}
