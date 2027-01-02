package com.tvdroid17;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.ArrayList;
import java.util.List;

/** Only twenty public metadata records, never image bytes. Avoids two requests on a fresh process. */
final class CatalogueStore {
    static final long AGE_MS = 86_400_000L;
    private final SharedPreferences preferences;
    CatalogueStore(Context context) {
        // v6 invalidates the older Cinemeta catalogues: the list is now the hot titles of TMDB.
        preferences = context.getSharedPreferences("cinemeta_catalogue_v6", Context.MODE_PRIVATE);
    }
    /** A stored catalogue is only reusable within the same day and never from the future. */
    static boolean isFresh(long storedAt, long now) {
        long elapsed = now - storedAt;
        return elapsed >= 0 && elapsed < AGE_MS;
    }
    long age() { return Math.max(0, System.currentTimeMillis() - preferences.getLong("time", 0)); }
    List<ArtworkPolicy.Item> read() {
        if (!isFresh(preferences.getLong("time", 0), System.currentTimeMillis())) return new ArrayList<>();
        return CatalogueJson.read(preferences.getString("items", "[]"));
    }
    void save(List<ArtworkPolicy.Item> items) {
        try {
            preferences.edit().putString("items", CatalogueJson.write(items))
                    .putLong("time", System.currentTimeMillis()).apply();
        } catch (Exception invalid) { /* Metadata caching never blocks the live artwork. */ }
    }
}
