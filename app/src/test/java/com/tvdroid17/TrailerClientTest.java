package com.tvdroid17;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

public class TrailerClientTest {
    @Test public void frenchDubbedTrailerBeatsSubtitledAndEnglishVersions() throws Exception {
        JSONArray videos = new JSONArray()
                .put(video("english1", "en", "Official trailer", "YouTube", "Trailer", true))
                .put(video("frenchVOST", "fr", "Bande-annonce VOST", "YouTube", "Trailer", true))
                .put(video("frenchVF1", "fr", "Bande-annonce VF", "YouTube", "Trailer", false));
        assertEquals("frenchVF1", TrailerClient.selectTrailer(videos, "en"));
    }

    @Test public void originalLanguageBeatsEnglishWhenNoFrenchExists() throws Exception {
        JSONArray videos = new JSONArray()
                .put(video("english1", "en", "Official trailer", "YouTube", "Trailer", true))
                .put(video("japanese1", "ja", "Trailer", "YouTube", "Trailer", false));
        assertEquals("japanese1", TrailerClient.selectTrailer(videos, "ja"));
    }

    @Test public void unsupportedVideosAndInvalidKeysAreIgnored() throws Exception {
        JSONArray videos = new JSONArray()
                .put(video("abc", "fr", "VF", "YouTube", "Trailer", true))
                .put(video("vimeo01", "fr", "VF", "Vimeo", "Trailer", true))
                .put(video("teaser1", "fr", "VF", "YouTube", "Teaser", true));
        assertNull(TrailerClient.selectTrailer(videos, "en"));
    }

    @Test public void equalScoresKeepTheFirstTmdbResult() throws Exception {
        JSONArray videos = new JSONArray()
                .put(video("first01", "fr", "VF", "YouTube", "Trailer", true))
                .put(video("second1", "fr", "VF", "YouTube", "Trailer", true));
        assertEquals("first01", TrailerClient.selectTrailer(videos, "en"));
    }

    private static JSONObject video(String key, String language, String name,
            String site, String type, boolean official) throws Exception {
        return new JSONObject().put("key", key).put("iso_639_1", language).put("name", name)
                .put("site", site).put("type", type).put("official", official);
    }
}
