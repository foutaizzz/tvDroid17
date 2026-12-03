package com.tvdroid17;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;

/** Resolves a playable YouTube trailer from TMDB metadata using the catalogue IMDb id. */
final class TrailerClient {
    private static final String BASE = "https://api.themoviedb.org/3";
    private final TokenStore tokens;
    private final TmdbHttpClient http;

    TrailerClient(Context context) {
        tokens = new TokenStore(context);
        http = new TmdbHttpClient(tokens::token);
    }

    boolean isConfigured() { return tokens.isConfigured(); }

    String findTrailerKey(ArtworkPolicy.Item item) throws IOException {
        if (!isConfigured() || !ArtworkPolicy.hasDetail(item)) return null;
        int tmdbId = tmdbId(item);
        if (tmdbId <= 0) return null;

        String kind = item.tmdbKind();
        JSONObject details = request(BASE + "/" + kind + "/" + tmdbId
                + "?append_to_response=videos&language=fr-FR");
        JSONObject videoBlock = details.optJSONObject("videos");
        JSONArray videos = videoBlock == null ? null : videoBlock.optJSONArray("results");
        if (videos == null) return null;
        String originalLanguage = details.optString("original_language", "");
        return selectTrailer(videos, originalLanguage);
    }

    static String selectTrailer(JSONArray videos, String originalLanguage) {
        String selectedKey = null;
        int selectedScore = Integer.MIN_VALUE;
        for (int i = 0; i < videos.length(); i++) {
            JSONObject video = videos.optJSONObject(i);
            if (video == null || !"YouTube".equalsIgnoreCase(video.optString("site"))
                    || !"Trailer".equalsIgnoreCase(video.optString("type"))) continue;
            String key = video.optString("key", "");
            if (!key.matches("[A-Za-z0-9_-]{6,20}")) continue;
            String language = video.optString("iso_639_1", "");
            int languageScore = "fr".equalsIgnoreCase(language) ? 400
                    : !originalLanguage.isEmpty() && originalLanguage.equalsIgnoreCase(language) ? 300
                    : "en".equalsIgnoreCase(language) ? 200
                    : language.isEmpty() || "xx".equalsIgnoreCase(language) ? 100 : 0;
            // Among the French trailers, the dubbed one (VF) is preferred to the subtitled
            // one (VOST): its sound is French too.
            String name = video.optString("name", "").toUpperCase(java.util.Locale.ROOT);
            int dubbingScore = name.contains("VF") ? 20 : name.contains("VOST") || name.contains("VOF") ? 0 : 10;
            int score = languageScore * 10 + dubbingScore + (video.optBoolean("official") ? 1 : 0);
            if (score > selectedScore) {
                selectedScore = score;
                selectedKey = key;
            }
        }
        return selectedKey;
    }

    /**
     * The TMDB identifier of the item. The trending list knows it; the other catalogues are
     * matched by their IMDb identifier, which TMDB no longer resolves for the recent titles.
     */
    private int tmdbId(ArtworkPolicy.Item item) throws IOException {
        if (item.tmdbId != null && item.tmdbId.matches("[0-9]{1,9}")) {
            try { return Integer.parseInt(item.tmdbId); }
            catch (NumberFormatException ignored) { /* The lookup below is used instead. */ }
        }
        JSONObject found = request(BASE + "/find/" + item.id + "?external_source=imdb_id&language=fr-FR");
        JSONArray matches = found.optJSONArray("movie".equals(item.type) ? "movie_results" : "tv_results");
        if (matches == null || matches.length() == 0) return -1;
        return matches.optJSONObject(0) == null ? -1 : matches.optJSONObject(0).optInt("id", -1);
    }

    void cancel() {
        http.cancel();
    }

    private JSONObject request(String address) throws IOException {
        return http.get(address);
    }
}
