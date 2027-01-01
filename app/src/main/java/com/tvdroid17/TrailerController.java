package com.tvdroid17;

import android.os.Handler;
import android.view.View;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** YouTube warm-up, delayed playback, lookup cache and synchronized Home chrome. */
final class TrailerController {
    private final Handler handler;
    private final TrailerClient client;
    private final View artworkTarget;
    private final View topButtons;
    private final View grid;
    private final ArtworkBackdropView artworkView;
    private final ArtworkSlideshow slideshow;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    /** Session-bounded lookup memo: least-recently-used entries are evicted past the cap. */
    private final Map<String, String> keyCache = new LinkedHashMap<>(16, 0.75f, true);
    private final Set<String> completedLookups = new HashSet<>();
    private static final int MAX_CACHE_ENTRIES = 200;
    private Future<?> lookup;
    private ArtworkPolicy.Item lookupItem;
    private int lookupGeneration;
    private int generation;
    private boolean delayElapsed, lookupDone, surfaceActive;
    private boolean playing, uiHidden, attempted, playerReady, playRequested;
    private String pendingKey;

    private final Runnable delay = () -> {
        delayElapsed = true;
        maybeStart(generation);
    };
    private final Runnable hideInfo = () -> hideDetails(generation);
    private final Runnable startTimeout = () -> finishTrailer(generation);

    TrailerController(TrailerClient client, Handler handler, View artworkTarget, View topButtons,
            View grid, ArtworkBackdropView artworkView, ArtworkSlideshow slideshow) {
        this.client = client;
        this.handler = handler;
        this.artworkTarget = artworkTarget;
        this.topButtons = topButtons;
        this.grid = grid;
        this.artworkView = artworkView;
        this.slideshow = slideshow;
    }

    boolean hasActiveSurface() {
        return surfaceActive || playing;
    }

    boolean isActiveOrHidden() {
        return surfaceActive || playing || uiHidden;
    }

    void beginFocus() {
        clearFocus();
        // Focus may be retained across an activity return, so always freeze the slideshow here.
        slideshow.setHeld(true);
        int currentGeneration = generation;
        ArtworkPolicy.Item selected = artworkView.currentItem();
        attempted = false;
        delayElapsed = false;
        playerReady = false;
        playRequested = false;
        if (selected == null || !client.isConfigured() || !ArtworkPolicy.hasDetail(selected)) return;
        String itemKey = itemKey(selected);
        lookupDone = completedLookups.contains(itemKey);
        pendingKey = keyCache.get(itemKey);
        handler.postDelayed(delay, 5_000L);
        prepareLookup(selected);
        maybeStart(currentGeneration);
    }

    void clearFocus() {
        boolean restoreChrome = uiHidden;
        generation++;
        handler.removeCallbacks(delay);
        handler.removeCallbacks(hideInfo);
        handler.removeCallbacks(startTimeout);
        surfaceActive = false;
        playing = false;
        uiHidden = false;
        attempted = false;
        delayElapsed = false;
        playerReady = false;
        playRequested = false;
        artworkTarget.animate().cancel();
        artworkTarget.setAlpha(1f);
        artworkView.stopTrailer();
        artworkView.setTopTitleVisible(true, 0L);
        if (restoreChrome) animateHomeChrome(true, 350L);
    }

    void finishVisible() {
        finishTrailer(generation);
    }

    void pause() {
        clearFocus();
        cancelLookup();
    }

    void close() {
        pause();
        worker.shutdownNow();
    }

    void prepareLookup(ArtworkPolicy.Item item) {
        if (item == null || !client.isConfigured() || !ArtworkPolicy.hasDetail(item)) return;
        String key = itemKey(item);
        if (completedLookups.contains(key)) {
            if (artworkView.currentItem() == item) {
                lookupDone = true;
                pendingKey = keyCache.get(key);
                if (artworkTarget.hasFocus()) maybeStart(generation);
            }
            return;
        }
        if (item == lookupItem && lookup != null) return;

        // Only the newest item's warm-up matters. Supersede any older request instead of letting
        // it run: on a slow network the single worker would otherwise pile up one stale lookup
        // per slide, delaying the current item's trailer and keeping the network busy on pause.
        cancelLookup();
        // Completed answers are cached for the next visit (see cacheResult); a superseded
        // lookup is simply retried when its item comes back into focus.
        lookupItem = item;
        lookupDone = false;
        pendingKey = null;
        int currentLookupGeneration = ++lookupGeneration;
        lookup = worker.submit(() -> {
            // A cancelled task must not poison the next socket on this single-thread executor.
            Thread.interrupted();
            String result = null;
            boolean succeeded = false;
            try {
                result = client.findTrailerKey(item);
                succeeded = true;
            } catch (Exception error) {
                android.util.Log.w("Trailer", "Trailer lookup failed", error);
            }
            final String trailerKey = result;
            final boolean cacheResult = succeeded;
            handler.post(() -> {
                cacheResult(keyCache, completedLookups, key, trailerKey, cacheResult);
                if (currentLookupGeneration != lookupGeneration) return;
                lookup = null;
                lookupItem = null;
                if (artworkView.currentItem() != item) return;
                lookupDone = true;
                pendingKey = trailerKey;
                if (artworkTarget.hasFocus()) maybeStart(generation);
            });
        });
    }

    /** Only completed TMDB responses are cached; errors and cancellations remain retryable. */
    static void cacheResult(Map<String, String> cache, Set<String> completed,
            String key, String value, boolean succeeded) {
        if (!succeeded) return;
        cache.put(key, value);
        completed.add(key);
        // Bound the memo: past the cap, evict the eldest entries together so the cache of
        // trailer keys and the set of completed lookups never grow without limit.
        while (cache.size() > MAX_CACHE_ENTRIES) {
            java.util.Iterator<String> iterator = cache.keySet().iterator();
            if (!iterator.hasNext()) break;
            String eldest = iterator.next();
            iterator.remove();
            completed.remove(eldest);
        }
    }

    void cancelLookup() {
        lookupGeneration++;
        if (lookup != null) {
            lookup.cancel(true);
            lookup = null;
        }
        lookupItem = null;
        client.cancel();
    }

    private void maybeStart(int expectedGeneration) {
        if (expectedGeneration != generation || !artworkTarget.hasFocus() || !lookupDone) return;
        if (!surfaceActive) {
            if (attempted || pendingKey == null || pendingKey.isEmpty()) return;
            attempted = true;
            // Warm up behind the still image; playback waits for the five-second dwell.
            slideshow.setHeld(true);
            surfaceActive = true;
            playing = false;
            artworkView.prepareTrailer(pendingKey, new TrailerWebView.Listener() {
                @Override public void onReady() {
                    if (expectedGeneration != generation || !artworkTarget.hasFocus()) return;
                    playerReady = true;
                    maybeStart(expectedGeneration);
                }

                @Override public void onPlaying() {
                    if (expectedGeneration != generation || !artworkTarget.hasFocus()) return;
                    slideshow.setHeld(true);
                    playing = true;
                    handler.removeCallbacks(startTimeout);
                    handler.postDelayed(() -> {
                        if (expectedGeneration == generation && playing && artworkTarget.hasFocus()) {
                            artworkView.revealTrailer();
                        }
                    }, 900L);
                    handler.postDelayed(hideInfo, 4_000L);
                }

                @Override public void onEnded() {
                    if (expectedGeneration == generation) finishTrailer(expectedGeneration);
                }

                @Override public void onUnavailable(String reason) {
                    if (expectedGeneration == generation) finishTrailer(expectedGeneration);
                }
            });
        }
        if (delayElapsed && playerReady && !playRequested) {
            playRequested = true;
            artworkView.startTrailer();
            handler.postDelayed(startTimeout, 15_000L);
        }
    }

    private String itemKey(ArtworkPolicy.Item item) {
        return item.type + ":" + item.id;
    }

    private void hideDetails(int expectedGeneration) {
        if (expectedGeneration != generation || !playing || !artworkTarget.hasFocus()) return;
        uiHidden = true;
        artworkTarget.animate().cancel();
        artworkTarget.animate().alpha(0f).setDuration(400L).start();
        artworkView.setTopTitleVisible(false, 400L);
        animateHomeChrome(false, 400L);
    }

    private void finishTrailer(int expectedGeneration) {
        if (expectedGeneration != generation || !surfaceActive) return;
        handler.removeCallbacks(startTimeout);
        handler.removeCallbacks(hideInfo);
        surfaceActive = false;
        playing = false;
        uiHidden = false;
        artworkTarget.animate().cancel();
        artworkTarget.setAlpha(0f);
        artworkTarget.animate().alpha(1f).setDuration(350L).start();
        artworkView.setTopTitleVisible(true, 350L);
        animateHomeChrome(true, 350L);
        artworkView.fadeOutTrailer(null);
    }

    private void animateHomeChrome(boolean visible, long duration) {
        animateAlpha(topButtons, visible, duration);
        animateAlpha(grid, visible, duration);
    }

    private void animateAlpha(View view, boolean visible, long duration) {
        if (view == null) return;
        view.animate().cancel();
        if (visible) view.setAlpha(0f);
        view.animate().alpha(visible ? 1f : 0f).setDuration(duration).start();
    }
}
