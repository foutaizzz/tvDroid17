package com.tvdroid17;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * The hot titles of the day, from TMDB: the same idea as the "Hot Right Now" row of the
 * streaming applications. The trending list mixes films and series, and it is refreshed
 * once a day by the catalogue store.
 *
 * The TMDB token is not compiled into the APK: it is read from the television at runtime
 * (see TokenStore). Without it the launcher keeps the Cinemeta catalogues.
 */
final class TrendingClient {
    private static final String BASE = "https://api.themoviedb.org/3";
    private static final int MAX_RESPONSE = 512 * 1024;
    private static final int MAX_TITLES = 20;
    private static final int WORKERS = 5;
    private static final int TIMEOUT_MS = 6_000;

    private final TokenStore tokens;
    private final ExecutorService pool = Executors.newFixedThreadPool(WORKERS);
    private final Set<HttpURLConnection> connections = Collections.synchronizedSet(new LinkedHashSet<>());
    private final List<Future<?>> pending = new ArrayList<>();

    TrendingClient(Context context) {
        tokens = new TokenStore(context);
    }

    boolean isConfigured() { return tokens.isConfigured(); }

    /** Stops the requests in flight when the launcher leaves the foreground. */
    void cancel() {
        List<Future<?>> futures;
        synchronized (this) {
            futures = new ArrayList<>(pending);
            pending.clear();
        }
        for (Future<?> future : futures) future.cancel(true);
        synchronized (connections) {
            for (HttpURLConnection connection : connections) connection.disconnect();
            connections.clear();
        }
    }

    /**
     * The trending titles, in their order. Every title needs its IMDb id: the artwork server
     * and the trailer lookup are keyed by it, and TMDB only gives it on the details of each
     * title, so they are fetched side by side.
     */
    List<ArtworkPolicy.Item> load() throws IOException {
        JSONObject trending = request(BASE + "/trending/all/day?language=fr-FR");
        JSONArray results = trending.optJSONArray("results");
        if (results == null || results.length() == 0) throw new IOException("No trending titles");
        List<Title> titles = new ArrayList<>();
        for (int n = 0; n < Math.min(MAX_TITLES, results.length()); n++) {
            JSONObject entry = results.optJSONObject(n);
            if (entry == null) continue;
            titles.add(new Title("tv".equals(entry.optString("media_type")) ? "series" : "movie",
                    entry.optInt("id"), entry.optString("title"), entry.optString("overview"),
                    entry.optString("backdrop_path"), entry.optJSONArray("genre_ids")));
        }
        if (titles.isEmpty()) throw new IOException("No trending titles");
        List<Future<String>> identifiers = new ArrayList<>();
        synchronized (this) {
            for (Title title : titles) {
                Future<String> identifier = pool.submit(() -> imdbId(title));
                identifiers.add(identifier);
                pending.add(identifier);
            }
        }
        List<ArtworkPolicy.Item> items = new ArrayList<>();
        for (int n = 0; n < titles.size(); n++) {
            String identifier;
            try {
                identifier = identifiers.get(n).get();
            } catch (Exception unavailable) {
                if (Thread.currentThread().isInterrupted()) throw new IOException("Cancelled");
                continue;
            }
            if (identifier == null || identifier.isEmpty()) continue;
            items.add(titles.get(n).toItem(identifier));
        }
        if (items.isEmpty()) throw new IOException("No trending title with an IMDb id");
        return items;
    }

    private String imdbId(Title title) {
        // A previous task may have left the thread interrupted: the flag is cleared, or every
        // socket read of this one would fail.
        Thread.interrupted();
        try {
            JSONObject details = request(BASE + "/" + title.kind() + "/" + title.id
                    + "?append_to_response=external_ids");
            JSONObject external = details.optJSONObject("external_ids");
            String identifier = external == null ? "" : external.optString("imdb_id", "");
            return identifier.matches("tt[0-9]+") ? identifier : "";
        } catch (IOException | RuntimeException unavailable) {
            return "";
        }
    }

    private JSONObject request(String address) throws IOException {
        // A kept-alive connection may have been closed by the server in the meantime: a
        // second try opens a fresh one and succeeds.
        try {
            return openRequest(address);
        } catch (IOException failed) {
            if (Thread.currentThread().isInterrupted()) throw failed;
            return openRequest(address);
        }
    }

    private JSONObject openRequest(String address) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
        connections.add(connection);
        try {
            connection.setRequestMethod("GET");
            connection.setUseCaches(false);
            connection.setConnectTimeout(4_000);
            connection.setReadTimeout(6_000);
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("Authorization", "Bearer " + tokens.token());
            connection.setRequestProperty("Cache-Control", "no-store");
            int status = connection.getResponseCode();
            if (status != HttpURLConnection.HTTP_OK) throw new IOException("TMDB HTTP " + status);
            if (connection.getContentLengthLong() > MAX_RESPONSE) throw new IOException("TMDB response too large");
            try (InputStream input = connection.getInputStream();
                 ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8_192];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (bytes.size() + count > MAX_RESPONSE) throw new IOException("TMDB response too large");
                    bytes.write(buffer, 0, count);
                }
                return new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
            } catch (Exception invalid) {
                if (invalid instanceof IOException) throw (IOException) invalid;
                throw new IOException("Invalid TMDB response", invalid);
            }
        } finally {
            connection.disconnect();
            connections.remove(connection);
        }
    }

    /** One trending title, before its IMDb id is known. */
    private static final class Title {
        private final String type, title, overview, backdrop;
        private final int id;
        private final JSONArray genres;

        Title(String type, int id, String title, String overview, String backdrop, JSONArray genres) {
            this.type = type;
            this.id = id;
            this.title = title;
            this.overview = overview;
            this.backdrop = backdrop;
            this.genres = genres;
        }

        String kind() { return "series".equals(type) ? "tv" : "movie"; }

        ArtworkPolicy.Item toItem(String identifier) {
            // The backdrop comes from TMDB itself: it is the same artwork, and a tenth of the
            // weight of the 4K one, which matters on a television with little free memory.
            String background = backdrop.isEmpty() ? ""
                    : "https://image.tmdb.org/t/p/w1920" + backdrop;
            String logo = "https://images.metahub.space/logo/medium/" + identifier + "/img";
            ArtworkPolicy.Item item = new ArtworkPolicy.Item(type, identifier, title, background, logo,
                    genreNames(), overview);
            // The TMDB identifier is kept: the trailers and the French summaries are reached
            // directly through it, the IMDb lookup failing on the recent titles.
            item.tmdbId = String.valueOf(id);
            return item;
        }

        private String genreNames() {
            if (genres == null) return "";
            List<String> names = new ArrayList<>();
            for (int n = 0; n < Math.min(4, genres.length()); n++) {
                String name = genreName(genres.optInt(n, -1));
                if (!name.isEmpty() && !names.contains(name)) names.add(name);
            }
            List<String> french = new ArrayList<>();
            for (String name : names) french.add(ArtworkPolicy.frenchGenre(name));
            return String.join(" · ", french);
        }
    }

    /** The TMDB genre identifiers are stable; their names are then translated like the others. */
    private static String genreName(int id) {
        switch (id) {
            case 28: return "Action";
            case 12: return "Adventure";
            case 16: return "Animation";
            case 35: return "Comedy";
            case 80: return "Crime";
            case 99: return "Documentary";
            case 18: return "Drama";
            case 10751: return "Family";
            case 14: return "Fantasy";
            case 36: return "History";
            case 27: return "Horror";
            case 10402: return "Music";
            case 9648: return "Mystery";
            case 10749: return "Romance";
            case 878: return "Sci-Fi";
            case 53: return "Thriller";
            case 10752: return "War";
            case 37: return "Western";
            default: return "";
        }
    }
}
