package com.tvdroid17;

import java.util.HashMap;
import java.util.Map;

/**
 * Collision-free stable ids for the app grid. String.hashCode() lets two different app
 * components share an id, which makes RecyclerView confuse their tiles on reload; this
 * registry hands out a unique id per key for the adapter's lifetime instead.
 */
final class StableIds {
    private final Map<String, Long> ids = new HashMap<>();
    private long nextId = 1L;

    long idFor(String key) {
        Long id = ids.get(key);
        if (id == null) {
            id = nextId++;
            ids.put(key, id);
        }
        return id;
    }
}
