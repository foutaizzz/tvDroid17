package com.tvdroid17;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URLEncoder;

/** Optional French plot summaries from TMDB; Cinemeta remains the catalog and fallback source. */
final class FrenchDescriptionClient {
    private static final String BASE = "https://api.themoviedb.org/3";
    private static final long FOUND_TTL = 30L * 24 * 60 * 60 * 1000;
    private static final long MISSING_TTL = 7L * 24 * 60 * 60 * 1000;
    /** Hard cap on stored summaries; beyond it the oldest entries (by save time) are dropped. */
    private static final int MAX_ENTRIES = 500;

    private final TokenStore tokens;
    private final TmdbHttpClient http;
    private final SharedPreferences cache;

    /** An entry is usable while the clock sits within [savedAt, savedAt + TTL); found summaries
     *  live longer than negative (empty) ones. A future stamp is never usable. */
    static boolean isFreshEntry(long savedAt, String description, long now) {
        boolean found = description != null && !description.isEmpty();
        long ttl = found ? FOUND_TTL : MISSING_TTL;
        long age = now - savedAt;
        return age >= 0 && age < ttl;
    }

    /** Keys of the oldest entries (by save time) that exceed the cap. */
    static java.util.List<String> oldestBeyondLimit(java.util.Map<String, Long> saved, int maxEntries) {
        if (saved.size() <= maxEntries) return java.util.Collections.emptyList();
        java.util.List<java.util.Map.Entry<String, Long>> byAge = new java.util.ArrayList<>(saved.entrySet());
        byAge.sort(java.util.Comparator.comparingLong(java.util.Map.Entry::getValue));
        java.util.List<String> drop = new java.util.ArrayList<>();
        for (int i = 0; i < saved.size() - maxEntries; i++) drop.add(byAge.get(i).getKey());
        return drop;
    }

    FrenchDescriptionClient(Context context) {
        tokens = new TokenStore(context);
        http = new TmdbHttpClient(tokens::token);
        cache = context.getApplicationContext().getSharedPreferences("french_descriptions", Context.MODE_PRIVATE);
    }

    boolean isConfigured() { return tokens.isConfigured(); }

    void cancel() {
        http.cancel();
    }

    String load(ArtworkPolicy.Item item) throws IOException {
        if (!isConfigured() || item == null || !"movie".equals(item.type) && !"series".equals(item.type)
                || item.id == null || !item.id.matches("tt[0-9]+")) return "";
        // Version the cache so earlier empty IMDb-only lookups are retried, and so the entries
        // that held an English summary under a French label are not reused.
        String key = "v5_" + item.type + "_" + item.id;
        String cached = readCache(key);
        if (cached != null) return cached;

        String kind = item.tmdbKind();
        // The trending list knows the TMDB identifier: it is used directly, because TMDB no
        // longer resolves the IMDb identifier of the recent titles.
        if (item.tmdbId != null && item.tmdbId.matches("[0-9]{1,9}")) {
            String french = frenchOverview(kind, Integer.parseInt(item.tmdbId));
            return saveCache(key, french);
        }
        JSONObject matches = request(BASE + "/find/" + item.id + ".json?external_source=imdb_id&language=fr-FR");
        JSONArray results = matches.optJSONArray("movie".equals(item.type) ? "movie_results" : "tv_results");
        if (results == null || results.length() == 0) {
            String query = URLEncoder.encode(item.title, "UTF-8");
            matches = request(BASE + "/search/" + kind + "?query=" + query + "&language=fr-FR");
            results = matches.optJSONArray("results");
        }
        if (results == null) return saveCache(key, "");
        for (int n = 0; n < Math.min(3, results.length()); n++) {
            JSONObject match = results.optJSONObject(n);
            if (match == null || match.optInt("id", -1) <= 0) continue;
            // The fr-FR overview is the French text when TMDB has a French translation, and the
            // original-language text otherwise. Only the translation list tells the two apart,
            // so only a real French summary is returned: without one the caller keeps the
            // English summary of the catalogue.
            try {
                JSONObject translations = request(BASE + "/" + kind + "/" + match.optInt("id") + "/translations");
                String french = parseFrenchOverview(translations, "");
                if (!french.isEmpty()) return saveCache(key, french);
            } catch (IOException unavailable) {
                if (Thread.currentThread().isInterrupted()) throw unavailable;
                // The best available summary can be shown once, but a network failure must not
                // become a cached positive or negative translation result.
                String overview = match.optString("overview", "").trim();
                if (!overview.isEmpty()) return overview;
                throw unavailable;
            }
        }
        return saveCache(key, "");
    }

    /** The French summary of a title, by its TMDB identifier. */
    private String frenchOverview(String kind, int tmdbId) throws IOException {
        JSONObject translations = request(BASE + "/" + kind + "/" + tmdbId + "/translations");
        return parseFrenchOverview(translations, "");
    }

    private String readCache(String key) {
        String saved = cache.getString(key, null);
        if (saved == null) return null;
        try {
            JSONObject entry = new JSONObject(saved);
            String description = entry.optString("description");
            return isFreshEntry(entry.optLong("savedAt", 0), description, System.currentTimeMillis())
                    ? description : null;
        } catch (Exception invalid) {
            return null;
        }
    }

    private String saveCache(String key, String description) {
        try {
            purgeExpired();
            cache.edit().putString(key, new JSONObject().put("description", description)
                    .put("savedAt", System.currentTimeMillis()).toString()).apply();
        } catch (Exception ignored) { /* A cache failure must not hide a valid description. */ }
        return description;
    }

    /** Drops TTL-expired entries and, if the store still exceeds {@link #MAX_ENTRIES}, the oldest. */
    private void purgeExpired() {
        long now = System.currentTimeMillis();
        SharedPreferences.Editor editor = null;
        java.util.Map<String, Long> saved = new java.util.HashMap<>();
        for (java.util.Map.Entry<String, ?> entry : cache.getAll().entrySet()) {
            Object value = entry.getValue();
            Long freshSavedAt = null;
            if (value instanceof String) {
                try {
                    JSONObject entryJson = new JSONObject((String) value);
                    String description = entryJson.optString("description");
                    long stamp = entryJson.optLong("savedAt", 0);
                    if (isFreshEntry(stamp, description, now)) freshSavedAt = stamp;
                } catch (Exception invalid) { /* falls through: drop the entry below. */ }
            }
            if (freshSavedAt != null) {
                saved.put(entry.getKey(), freshSavedAt);
            } else {
                if (editor == null) editor = cache.edit();
                editor.remove(entry.getKey());
            }
        }
        // Deterministic, cheap bound: keep the most recently saved summaries.
        for (String key : oldestBeyondLimit(saved, MAX_ENTRIES)) {
            if (editor == null) editor = cache.edit();
            editor.remove(key);
        }
        if (editor != null) editor.apply();
    }

    private JSONObject request(String address) throws IOException {
        return http.get(address);
    }

    static String parseFrenchOverview(String body, String fallback) {
        try {
            return parseFrenchOverview(new JSONObject(body), fallback);
        } catch (Exception invalid) {
            return fallback;
        }
    }

    static String parseFrenchOverview(JSONObject root, String fallback) {
        try {
            JSONArray translations = root.optJSONArray("translations");
            if (translations == null) return fallback;
            String anyFrench = "";
            for (int n = 0; n < translations.length(); n++) {
                JSONObject translation = translations.optJSONObject(n);
                if (translation == null || !"fr".equalsIgnoreCase(translation.optString("iso_639_1"))) continue;
                String overview = translation.optJSONObject("data") == null ? ""
                        : translation.optJSONObject("data").optString("overview", "").trim();
                if (overview.isEmpty()) continue;
                if ("FR".equalsIgnoreCase(translation.optString("iso_3166_1"))) return overview;
                if (anyFrench.isEmpty()) anyFrench = overview;
            }
            return anyFrench.isEmpty() ? fallback : anyFrench;
        } catch (Exception invalid) {
            return fallback;
        }
    }
}
