package com.tvdroid17;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

public class CatalogueJsonTest {
    @Test public void roundTripPreservesEveryField() {
        List<ArtworkPolicy.Item> saved = new ArrayList<>();
        ArtworkPolicy.Item movie = item("tt1234567");
        movie.tmdbId = "42";
        saved.add(movie);
        ArtworkPolicy.Item series = item("tt7654321");
        series.tmdbId = "";
        saved.add(series);

        List<ArtworkPolicy.Item> read = CatalogueJson.read(CatalogueJson.write(saved));
        assertEquals(2, read.size());
        ArtworkPolicy.Item first = read.get(0);
        assertEquals(movie.type, first.type);
        assertEquals(movie.id, first.id);
        assertEquals(movie.title, first.title);
        assertEquals(movie.background, first.background);
        assertEquals(movie.logo, first.logo);
        assertEquals(movie.genres, first.genres);
        assertEquals(movie.description, first.description);
        assertEquals("42", first.tmdbId);
        assertEquals("", read.get(1).tmdbId);
    }

    @Test public void cacheIsCappedAtTwentyRecords() {
        List<ArtworkPolicy.Item> saved = new ArrayList<>();
        for (int i = 0; i < 25; i++) saved.add(item("tt" + (1_000_000 + i)));
        assertEquals(20, CatalogueJson.read(CatalogueJson.write(saved)).size());
    }

    @Test public void invalidJsonYieldsAnEmptyCatalogue() {
        assertTrue(CatalogueJson.read("not json").isEmpty());
        assertTrue(CatalogueJson.read("{}").isEmpty());
    }

    @Test public void oneMalformedRecordInvalidatesTheWholeList() {
        String valid = CatalogueJson.write(java.util.Collections.singletonList(item("tt1234567")));
        String malformed = valid.substring(0, valid.length() - 1) + ",{\"type\":\"movie\"}]";
        assertTrue(CatalogueJson.read(malformed).isEmpty());
    }

    @Test public void recordsWithoutUsableArtworkOrImdbIdAreFiltered() {
        ArtworkPolicy.Item wrongHost = item("tt1234567");
        wrongHost = new ArtworkPolicy.Item(wrongHost.type, wrongHost.id, wrongHost.title,
                "https://evil.example.com/image.jpg", wrongHost.logo, wrongHost.genres, wrongHost.description);
        ArtworkPolicy.Item noImdb = item("tmdb-42");
        String json = CatalogueJson.write(java.util.Arrays.asList(wrongHost, noImdb, item("tt7654321")));
        List<ArtworkPolicy.Item> read = CatalogueJson.read(json);
        assertEquals(1, read.size());
        assertEquals("tt7654321", read.get(0).id);
    }

    private static ArtworkPolicy.Item item(String id) {
        return new ArtworkPolicy.Item("movie", id, "Film " + id,
                "https://image.tmdb.org/t/p/w1920/backdrop.jpg",
                "https://images.metahub.space/logo/medium/" + id + "/img",
                "Drame · Comédie", "Résumé du film");
    }
}
