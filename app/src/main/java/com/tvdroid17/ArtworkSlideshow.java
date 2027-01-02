package com.tvdroid17;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Owns transient artwork requests; lifecycle/network changes invalidate every old callback. */
final class ArtworkSlideshow {
    private static final long INTERVAL_MS = 10_000L;
    private static final long CATALOGUE_AGE_MS = 86_400_000L;
    private static final long RETRY_BASE_MS = 1_000L;
    private static final long RETRY_CAP_MS = 60_000L;
    /** After this many consecutive failures the carousel stops unattended retries until the next
     * resume, connectivity change or manual navigation. */
    static final int MAX_CONSECUTIVE_FAILURES = 8;
    /**
     * The French summary must never keep the description hidden: if TMDB does not answer in
     * time, the English one takes over. The delay is longer than the worst case of the two
     * TMDB requests, so a French summary that is merely slow is not cut short.
     */
    private static final long DESCRIPTION_FALLBACK_MS = 15_000L;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ExecutorService descriptionWorker = Executors.newSingleThreadExecutor();
    private final CinemetaClient client = new CinemetaClient();
    private final TrendingClient trending;
    private final FrenchDescriptionClient frenchDescriptions;
    private final ArtworkBackdropView view;
    private final CatalogueStore store;
    private List<ArtworkPolicy.Item> catalogue = new ArrayList<>();
    private long catalogueTime;
    private int position, generation, displayedPosition = -1, requestedPosition = -1;
    private int failedPosition = -1;
    private int consecutiveFailures;
    private final AutoAdvance autoAdvance = new AutoAdvance(INTERVAL_MS);
    private boolean resumed, online, held;
    private Future<?> pending;
    /**
     * Description loads in flight or queued, keyed by their future. Only the latest one used
     * to be tracked, so on a black-holing TMDB the single description thread piled up one task
     * per slide: the queue grew without bound and every resume replayed stale work before the
     * current slide's summary.
     */
    private final Map<Future<?>, String> descriptionTasks = new LinkedHashMap<>();
    private final Set<String> descriptionRequests = Collections.synchronizedSet(new HashSet<>());
    private final Runnable next = this::loadNext;
    private final Runnable descriptionFallback = this::applyDescriptionFallback;
    private ArtworkPolicy.Item descriptionFallbackItem;
    private String descriptionFallbackText = "";

    ArtworkSlideshow(ArtworkBackdropView view) {
        this.view = view;
        store = new CatalogueStore(view.getContext());
        trending = new TrendingClient(view.getContext());
        frenchDescriptions = new FrenchDescriptionClient(view.getContext());
        catalogue = store.read();
        if (!catalogue.isEmpty()) catalogueTime = SystemClock.elapsedRealtime() - store.age();
    }

    void resume(boolean connected) {
        held = false;
        resumed = true;
        online = connected;
        consecutiveFailures = 0;
        cancelAndClear();
        if (online) loadNext();
    }

    void setOnline(boolean connected) {
        if (online == connected) return;
        online = connected;
        consecutiveFailures = 0;
        cancelAndClear();
        cancelDescriptionLoads();
        if (resumed && online) loadNext();
    }

    void pause() {
        resumed = false;
        held = false;
        cancelAndClear();
        cancelDescriptionLoads();
        trending.cancel();
    }

    void close() {
        pause();
        trending.close();
        worker.shutdownNow();
        descriptionWorker.shutdownNow();
    }

    /** Keep the visible title stable while the user selects it, without retaining an offline image. */
    void setHeld(boolean selected) {
        if (held == selected) {
            if (selected) {
                // Always clear a queued advance on selection. A repeated focus notification can
                // arrive after a slide callback has already queued the next item.
                main.removeCallbacks(next);
                cancelPendingForSelection();
            }
            return;
        }
        if (selected) autoAdvance.hold(SystemClock.elapsedRealtime());
        else autoAdvance.unschedule(autoAdvance.remainingMs());
        main.removeCallbacks(next);
        held = selected;
        if (selected) cancelPendingForSelection();
        else if (resumed && online) postNext(autoAdvance.remainingMs());
    }

    private void cancelPendingForSelection() {
        // Freeze an upcoming slide, but let the visible title's optional logo finish loading.
        if (requestedPosition >= 0) {
            generation++;
            if (pending != null) pending.cancel(true);
            client.cancel();
            requestedPosition = -1;
            view.resolvePendingTitle();
        }
    }

    /** Manual navigation stays available while the automatic carousel is held on selection. */
    void move(int direction) {
        if (!resumed || !online || catalogue.isEmpty() || direction == 0) return;
        int from = requestedPosition >= 0 ? requestedPosition
                : failedPosition >= 0 ? failedPosition : displayedPosition;
        int target = Math.floorMod(Math.max(0, from) + (direction < 0 ? -1 : 1), catalogue.size());
        generation++;
        main.removeCallbacks(next);
        if (pending != null) pending.cancel(true);
        client.cancel();
        failedPosition = -1;
        loadSlot(target);
    }

    private void cancelAndClear() {
        generation++;
        main.removeCallbacks(next);
        if (pending != null) pending.cancel(true);
        client.cancel();
        requestedPosition = -1;
        failedPosition = -1;
        displayedPosition = -1;
        autoAdvance.reset();
        view.clear();
    }

    private void loadNext() {
        autoAdvance.reset();
        if (!resumed || !online || !ArtworkPolicy.canAutoAdvance(held)) return;
        loadSlot(position);
    }

    private void loadSlot(int target) {
        final int version = ++generation;
        final List<ArtworkPolicy.Item> known = catalogue;
        final boolean refresh = known.isEmpty() || SystemClock.elapsedRealtime() - catalogueTime >= CATALOGUE_AGE_MS;
        final int slot = target;
        requestedPosition = slot;
        pending = worker.submit(() -> {
            // A previous task may have left the thread interrupted: the flag is cleared, or
            // every socket read of this one would fail.
            Thread.interrupted();
            try {
                List<ArtworkPolicy.Item> items = refresh ? catalogue() : known;
                if (Thread.currentThread().isInterrupted()) return;
                if (items.isEmpty()) throw new IOException("Empty artwork catalogue");
                if (refresh) main.post(() -> {
                    if (version != generation || !resumed || !online) return;
                    // A bad first image must not make every retry fetch the same catalogue again.
                    catalogue = items;
                    catalogueTime = SystemClock.elapsedRealtime();
                    store.save(items);
                });
                ArtworkPolicy.Item item = items.get(slot % items.size());
                // Publish a slide only after its background and optional logo have both resolved.
                // loadLogo returns null when no usable logo exists, so the title is then shown as
                // the definitive fallback instead of appearing before a logo that is still loading.
                CinemetaClient.Frame frame = client.load(item);
                main.post(() -> {
                    if (version != generation || !resumed || !online) return;
                    catalogue = items;
                    consecutiveFailures = 0;
                    position = (slot + 1) % items.size();
                    displayedPosition = slot % items.size();
                    failedPosition = -1;
                    requestedPosition = -1;
                    boolean translate = frenchDescriptions.isConfigured();
                    // Every slide change is one gesture: the artwork, the logo and title and
                    // the details block fade over the same duration, manual navigation included.
                    view.show(frame, translate);
                    loadFrenchDescription(item, frame.item.description);
                    scheduleNext(INTERVAL_MS);
                });
            } catch (IOException | RuntimeException unavailable) {
                android.util.Log.w("TvHomeArtwork", "Cinemeta artwork unavailable", unavailable);
                main.post(() -> {
                    if (version != generation || !resumed || !online) return;
                    requestedPosition = -1;
                    failedPosition = slot;
                    position = Math.floorMod(slot + 1, Math.max(1, catalogue.size()));
                    // A failed replacement is not a disconnection. Keep the last good frame
                    // until another one is ready; pause/offline still release all artwork.
                    view.resolvePendingTitle();
                    consecutiveFailures++;
                    if (canAutoRetry(consecutiveFailures)) {
                        scheduleNext(retryDelayMs(consecutiveFailures));
                    } else {
                        // A dead endpoint must not be polled every second forever. Keep the last
                        // good frame and stop unattended retries; the next resume, connectivity
                        // change or manual navigation clears the counter and restarts the carousel.
                        android.util.Log.w("TvHomeArtwork",
                                "Artwork unavailable after " + consecutiveFailures + " attempts; pausing auto-retry");
                        main.removeCallbacks(next);
                    }
                });
            }
        });
    }

    /**
     * The list of the day: the hot titles of TMDB, films and series together, like the
     * "Hot Right Now" row of the streaming applications. The Cinemeta catalogues are the
     * fallback when TMDB cannot be reached or when the television has no token.
     */
    private List<ArtworkPolicy.Item> catalogue() throws IOException {
        if (trending.isConfigured()) {
            try {
                List<ArtworkPolicy.Item> items = trending.load();
                if (!items.isEmpty()) return items;
            } catch (IOException | RuntimeException unavailable) {
                if (Thread.currentThread().isInterrupted()) throw unavailable instanceof IOException
                        ? (IOException) unavailable : new IOException("Trending list unavailable", unavailable);
                android.util.Log.w("TvHomeArtwork", "Trending list unavailable", unavailable);
            }
        }
        return client.catalogue();
    }

    /**
     * Backoff between failed artwork loads: 1 s, 2 s, 4 s … capped at 60 s. The historical
     * exponential backoff was capped at its own 1 s base, so retries had effectively been fixed
     * at one second; the cap now bounds the retry rate against a failing or dead endpoint.
     */
    static long retryDelayMs(int consecutiveFailures) {
        int shift = Math.min(Math.max(consecutiveFailures - 1, 0), 20);
        return Math.min(RETRY_BASE_MS << shift, RETRY_CAP_MS);
    }

    static boolean canAutoRetry(int consecutiveFailures) {
        return consecutiveFailures <= MAX_CONSECUTIVE_FAILURES;
    }

    private void scheduleNext(long delay) {
        main.removeCallbacks(next);
        autoAdvance.unschedule(delay);
        if (ArtworkPolicy.canAutoAdvance(held) && resumed && online) postNext(delay);
    }

    private void postNext(long delay) {
        autoAdvance.schedule(delay, SystemClock.elapsedRealtime());
        main.postDelayed(next, delay);
    }

    private void loadFrenchDescription(ArtworkPolicy.Item item, String fallback) {
        if (!frenchDescriptions.isConfigured()) return;
        String key = item.type + ":" + item.id;
        // The English summary stands in until the French one answers: it is only replaced when
        // the French text really arrives, and it is never left hidden.
        scheduleDescriptionFallback(item, fallback);
        purgeDescriptionQueue();
        if (!descriptionRequests.add(key)) return;
        Future<?> task = descriptionWorker.submit(() -> {
            // A previous task may have left the thread interrupted: the flag is cleared, or
            // every socket read of this one would fail.
            Thread.interrupted();
            try {
                String description = frenchDescriptions.load(item);
                main.post(() -> view.updateDescription(item, description.isEmpty() ? fallback : description));
            } catch (IOException | RuntimeException unavailable) {
                android.util.Log.d("TvHomeArtwork", "French description unavailable", unavailable);
                main.post(() -> view.updateDescription(item, fallback));
            } finally {
                descriptionRequests.remove(key);
            }
        });
        descriptionTasks.put(task, key);
    }

    /**
     * Drops queued description loads whose slide has passed, keeping the queue bounded to the
     * running request plus the newest one. A running load is left to finish: its summary stays
     * cached on its item, and updateDescription only applies it while that item is current.
     * Keys of cancelled tasks are released so the item can be requested again on a later visit.
     * Main thread only.
     */
    private void purgeDescriptionQueue() {
        Iterator<Map.Entry<Future<?>, String>> tasks = descriptionTasks.entrySet().iterator();
        while (tasks.hasNext()) {
            Map.Entry<Future<?>, String> entry = tasks.next();
            Future<?> task = entry.getKey();
            if (task.isDone()) {
                tasks.remove();
            } else if (task.cancel(false)) {
                // Never started: it will not remove its key in its own finally block.
                descriptionRequests.remove(entry.getValue());
                tasks.remove();
            }
        }
    }

    /**
     * Keeps the English summary ready in case the French one never arrives: a lost request, a
     * cancelled task or a connectivity change used to leave the description hidden for the
     * whole slide.
     */
    private void scheduleDescriptionFallback(ArtworkPolicy.Item item, String fallback) {
        main.removeCallbacks(descriptionFallback);
        descriptionFallbackItem = item;
        descriptionFallbackText = fallback == null ? "" : fallback;
        main.postDelayed(descriptionFallback, DESCRIPTION_FALLBACK_MS);
    }

    private void applyDescriptionFallback() {
        ArtworkPolicy.Item item = descriptionFallbackItem;
        if (item == null) return;
        // A late French summary still wins: the fallback only replaces a pending one.
        if (!view.isDescriptionPending(item)) return;
        view.updateDescription(item, descriptionFallbackText);
    }

    private void cancelDescriptionLoads() {
        for (Future<?> task : descriptionTasks.keySet()) task.cancel(true);
        descriptionTasks.clear();
        frenchDescriptions.cancel();
        descriptionRequests.clear();
        // The French summary is dropped: the English one takes over at once.
        applyDescriptionFallback();
    }
}
