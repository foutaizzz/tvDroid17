package com.tvdroid17;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Bounds of the stored-catalogue freshness check. */
public class CatalogueStoreTest {
    @Test public void freshAtSaveTimeAndJustBeforeAgeLimit() {
        assertTrue(CatalogueStore.isFresh(1_000_000L, 1_000_000L));
        assertTrue(CatalogueStore.isFresh(1_000_000L, 1_000_000L + CatalogueStore.AGE_MS - 1));
    }

    @Test public void staleAtAndBeyondTheAgeLimit() {
        assertFalse(CatalogueStore.isFresh(1_000_000L, 1_000_000L + CatalogueStore.AGE_MS));
        assertFalse(CatalogueStore.isFresh(1_000_000L, 1_000_000L + CatalogueStore.AGE_MS * 2));
    }

    @Test public void aFutureStampIsNeverFresh() {
        assertFalse(CatalogueStore.isFresh(1_000_000L, 999_999L));
    }
}
