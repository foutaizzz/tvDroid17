package com.tvdroid17;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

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
    private static final int MAX_TITLES = 20;
    private static final int WORKERS = 5;
    /**
     * Whole-list budget. Each IMDb lookup has its own 12 s deadline plus one retry, so waiting
     * for all twenty could take ~90 s on a degraded network before the first artwork frame.
     * Past this budget the titles already resolved are used; the others are skipped exactly as
     * if their own lookup had failed.
     */
    private static final long LOAD_DEADLINE_MS = 30_000L;

    private final TokenStore tokens;
    private final TmdbHttpClient http;
    private final ExecutorService pool = Executors.newFixedThreadPool(WORKERS);
    private final List<Future<?>> pending = new ArrayList<>();

    TrendingClient(Context context) {
        tokens = new TokenStore(context);
        http = new TmdbHttpClient(tokens::token);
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
        http.cancel();
    }

    /** Stops the pool permanently when the activity and its slideshow are destroyed. */
    void close() {
        cancel();
        pool.shutdownNow();
    }

    /**
     * The trending titles, in their order. Every title needs its IMDb id: the artwork server
     * and the trailer lookup are keyed by it, and TMDB only gives it on the details of each
     * title, so they are fetched side by side.
     */
    List<ArtworkPolicy.Item> load() throws IOException {
        final long deadline = System.nanoTime() + LOAD_DEADLINE_MS * 1_000_000L;
        JSONObject trending = request(BASE + "/trending/all/day?language=fr-FR");
        JSONArray results = trending.optJSONArray("results");
        if (results == null || results.length() == 0) throw new IOException("No trending titles");
        List<Title> titles = new ArrayList<>();
        for (int n = 0; n < Math.min(MAX_TITLES, results.length()); n++) {
            JSONObject entry = results.optJSONObject(n);
            if (entry == null) continue;
            String type = supportedType(entry.optString("media_type"));
            if (type == null) continue;
            titles.add(new Title(type, entry.optInt("id"), displayTitle(type, entry), entry.optString("overview"),
                    entry.optString("backdrop_path"), entry.optJSONArray("genre_ids")));
        }
        if (titles.isEmpty()) throw new IOException("No trending titles");
        List<Future<String>> identifiers = new ArrayList<>();
        synchronized (this) {
            try {
                for (Title title : titles) {
                    Future<String> identifier = pool.submit(() -> imdbId(title));
                    identifiers.add(identifier);
                    pending.add(identifier);
                }
            } catch (RuntimeException execFailure) {
                // The submissions happened but the futures never entered `identifiers` in full:
                // drop every partial reference instead of leaking them into the next load().
                pending.removeAll(identifiers);
                throw execFailure;
            }
        }
        List<ArtworkPolicy.Item> items = new ArrayList<>();
        try {
        for (int n = 0; n < titles.size(); n++) {
            Future<String> awaiting = identifiers.get(n);
            String identifier = awaitIdentifier(awaiting, deadline);
            synchronized (this) { pending.remove(awaiting); }
            if (System.nanoTime() >= deadline) {
                // Out of budget: stop the remaining lookups now instead of leaving them to
                // finish their own deadlines in the background while the slideshow waits.
                for (Future<String> pendingId : identifiers) pendingId.cancel(true);
                synchronized (this) { pending.removeAll(identifiers); }
                http.cancel();
                break;
            }
            if (identifier == null || identifier.isEmpty()) continue;
            items.add(titles.get(n).toItem(identifier));
        }
        } finally {
            // An interruption part-way through leaves futures behind: drop them here.
            synchronized (this) { pending.removeAll(identifiers); }
        }
        if (items.isEmpty()) throw new IOException("No trending title with an IMDb id");
        return items;
    }

    static String awaitIdentifier(Future<String> future) throws IOException {
        return awaitIdentifier(future, Long.MAX_VALUE);
    }

    /** Waits up to the shared list deadline; a lookup that misses it is skipped like a failure. */
    static String awaitIdentifier(Future<String> future, long deadlineNanos) throws IOException {
        try {
            return future.get(Math.max(1L, deadlineNanos - System.nanoTime()), TimeUnit.NANOSECONDS);
        } catch (TimeoutException expired) {
            future.cancel(true);
            return "";
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("Cancelled", interrupted);
        } catch (java.util.concurrent.CancellationException cancelled) {
            throw new IOException("Cancelled", cancelled);
        } catch (Exception unavailable) {
            return "";
        }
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
        return http.get(address);
    }

    static String supportedType(String mediaType) {
        if ("movie".equals(mediaType)) return "movie";
        if ("tv".equals(mediaType)) return "series";
        return null;
    }

    static String displayTitle(String type, JSONObject entry) {
        boolean series = "series".equals(type);
        String title = entry.optString(series ? "name" : "title");
        if (title.isEmpty()) title = entry.optString(series ? "original_name" : "original_title");
        if (title.isEmpty()) title = entry.optString(series ? "title" : "name");
        return title;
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
            case 10759: return "Action & Adventure";
            case 10762: return "Kids";
            case 10763: return "News";
            case 10764: return "Reality";
            case 10765: return "Sci-Fi & Fantasy";
            case 10766: return "Soap";
            case 10767: return "Talk";
            case 10768: return "War & Politics";
            default: return "";
        }
    }
}
