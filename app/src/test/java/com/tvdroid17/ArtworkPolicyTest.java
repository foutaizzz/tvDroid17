package com.tvdroid17;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public class ArtworkPolicyTest {
    @Test public void imageUrlsStayLimitedToExpectedHttpsHosts() {
        assertTrue(ArtworkPolicy.isImageUrl("https://image.tmdb.org/t/p/w1920/backdrop.jpg"));
        assertTrue(ArtworkPolicy.isImageUrl("https://images.metahub.space/logo/medium/tt123/img"));
        assertFalse(ArtworkPolicy.isImageUrl("http://image.tmdb.org/t/p/w1920/backdrop.jpg"));
        assertFalse(ArtworkPolicy.isImageUrl("https://example.com/backdrop.jpg"));
        assertFalse(ArtworkPolicy.isImageUrl("https://user@image.tmdb.org/backdrop.jpg"));
        assertFalse(ArtworkPolicy.isImageUrl("https://image.tmdb.org:444/backdrop.jpg"));
    }

    @Test public void artworkFallbacksKeepTheirExistingRules() {
        ArtworkPolicy.Item item = item("movie", 0);
        assertEquals("https://images.metahub.space/background/large/tt1000000/img",
                ArtworkPolicy.largeBackground(item));
        assertEquals("https://images.metahub.space/poster/medium/tt1000000/img",
                ArtworkPolicy.posterUrl(item));
        assertTrue(ArtworkPolicy.hasDetail(item));
        assertFalse(ArtworkPolicy.hasDetail(new ArtworkPolicy.Item(
                "movie", "not-an-imdb-id", "Title", item.background, "")));
    }

    @Test public void catalogueMixKeepsTenValidTitlesPerTypeAndAlternates() {
        List<ArtworkPolicy.Item> movies = new ArrayList<>();
        List<ArtworkPolicy.Item> series = new ArrayList<>();
        for (int n = 0; n < 12; n++) {
            movies.add(item("movie", n));
            series.add(item("series", n));
        }
        movies.add(item("movie", 0));
        movies.add(new ArtworkPolicy.Item("movie", "tt9999999", "Invalid", "https://example.com/image", ""));
        List<ArtworkPolicy.Item> mixed = ArtworkPolicy.mix(movies, series);
        assertEquals(20, mixed.size());
        for (int n = 0; n < 10; n++) {
            assertEquals("movie", mixed.get(n * 2).type);
            assertEquals("series", mixed.get(n * 2 + 1).type);
        }
    }

    @Test public void genreTranslationsRemainUnchanged() {
        assertEquals("Aventure", ArtworkPolicy.frenchGenre("Adventure"));
        assertEquals("Science-fiction", ArtworkPolicy.frenchGenre("Sci-Fi"));
        assertEquals("Science-fiction", ArtworkPolicy.frenchGenre("Science Fiction"));
        assertEquals("Action", ArtworkPolicy.frenchGenre("Action"));
        assertEquals("Action et aventure", ArtworkPolicy.frenchGenre("Action & Adventure"));
        assertEquals("Science-fiction et fantastique", ArtworkPolicy.frenchGenre("Sci-Fi & Fantasy"));
        assertEquals("Télé-réalité", ArtworkPolicy.frenchGenre("Reality"));
        assertEquals("Guerre et politique", ArtworkPolicy.frenchGenre("War & Politics"));
        assertEquals("", ArtworkPolicy.frenchGenre(null));
    }

    private static ArtworkPolicy.Item item(String type, int number) {
        String id = String.format("tt%07d", 1_000_000 + number);
        return new ArtworkPolicy.Item(type, id, type + number,
                "https://images.metahub.space/background/medium/" + id + "/img", "");
    }
}
