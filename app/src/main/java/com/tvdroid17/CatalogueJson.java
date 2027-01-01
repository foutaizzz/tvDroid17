package com.tvdroid17;

import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;

/**
 * (De)serialisation of the small daily metadata cache. No Android type, so the round trip,
 * the twenty-record cap and the atomic behaviour on malformed input are covered by JVM tests.
 */
final class CatalogueJson {
    private static final int MAX_ITEMS = 20;

    private CatalogueJson() { }

    static List<ArtworkPolicy.Item> read(String json) {
        List<ArtworkPolicy.Item> items = new ArrayList<>();
        try {
            JSONArray saved = new JSONArray(json);
            for (int n = 0; n < Math.min(saved.length(), MAX_ITEMS); n++) {
                JSONObject item = saved.getJSONObject(n);
                ArtworkPolicy.Item value = new ArtworkPolicy.Item(item.getString("type"), item.getString("id"),
                        item.getString("name"), item.getString("background"), item.optString("logo"),
                        item.optString("genres"), item.optString("description"));
                value.tmdbId = item.optString("tmdbId", "");
                // Entries without an IMDb id cannot drive the detail view, the trailer or the
                // French summary, so they are dropped here. Both catalogue sources only ever
                // write tt-prefixed ids (see TrendingClient.toItem and CinemetaClient), so this
                // only filters a corrupt or hand-edited cache.
                if (ArtworkPolicy.hasDetail(value) && ArtworkPolicy.isImageUrl(value.background)) items.add(value);
            }
        } catch (Exception invalid) {
            // One malformed record used to clear the whole saved list: keep that atomic
            // behaviour instead of trusting a half-read cache.
            items.clear();
        }
        return items;
    }

    static String write(List<ArtworkPolicy.Item> items) {
        JSONArray saved = new JSONArray();
        try {
            for (ArtworkPolicy.Item item : items) saved.put(new JSONObject()
                    .put("type", item.type).put("id", item.id).put("name", item.title)
                    .put("background", item.background).put("logo", item.logo)
                    .put("genres", item.genres).put("description", item.description)
                    .put("tmdbId", item.tmdbId));
        } catch (Exception invalid) { /* Metadata caching never blocks the live artwork. */ }
        return saved.toString();
    }
}
