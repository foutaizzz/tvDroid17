package com.tvdroid17;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.time.Year;
import java.util.List;

/** Public metadata and in-memory artwork only. No credentials, files or HTTP disk cache. */
final class CinemetaClient {
    private static final String BASE = "https://v3-cinemeta.strem.io";
    /** The panel is 1920x1080; backdrops are scaled to exactly that size. */
    private static final int SCREEN_WIDTH = 1920, SCREEN_HEIGHT = 1080;
    private final HttpSupport http = new HttpSupport();

    static final class Frame {
        final String title;
        final Bitmap background, logo;
        final ArtworkPolicy.Item item;
        final boolean logoPending;

        Frame(ArtworkPolicy.Item item, Bitmap background, Bitmap logo) {
            this(item, background, logo, false);
        }

        Frame(ArtworkPolicy.Item item, Bitmap background, Bitmap logo, boolean logoPending) {
            this.item = item;
            this.title = item.title;
            this.background = background;
            this.logo = logo;
            this.logoPending = logoPending;
        }
    }

    List<ArtworkPolicy.Item> catalogue() throws IOException {
        List<ArtworkPolicy.Item> movies = readCatalogue("movie");
        List<ArtworkPolicy.Item> series = readCatalogue("series");
        List<ArtworkPolicy.Item> mixed = ArtworkPolicy.mix(movies, series);
        if (mixed.isEmpty()) throw new IOException("No artwork available");
        return mixed;
    }

    private List<ArtworkPolicy.Item> readCatalogue(String type) throws IOException {
        // The New rows use the current-year catalogues. last-videos instead
        // ranks episodes from long-running shows and does not match New - Série.
        byte[] body = request(BASE + "/catalog/" + type + "/year.json?genre=" + Year.now().getValue(), false, 2_000_000);
        return parseCatalogue(type, new String(body, StandardCharsets.UTF_8));
    }

    static List<ArtworkPolicy.Item> parseCatalogue(String type, String json) throws IOException {
        List<ArtworkPolicy.Item> items = new ArrayList<>();
        try {
            JSONArray metas = new JSONObject(json).optJSONArray("metas");
            if (metas == null) return items;
            for (int i = 0; i < metas.length(); i++) {
                JSONObject meta = metas.optJSONObject(i);
                if (meta == null) continue;
                items.add(parseItem(type, meta));
            }
        } catch (JSONException invalid) {
            throw new IOException("Invalid catalogue", invalid);
        }
        return items;
    }

    Frame load(ArtworkPolicy.Item item) throws IOException {
        Frame first = loadBackground(item);
        return new Frame(item, first.background, loadLogo(item));
    }

    Frame loadBackground(ArtworkPolicy.Item item) throws IOException {
        IOException unavailableLarge = null;
        String large = ArtworkPolicy.largeBackground(item);
        if (!large.isEmpty() && !large.equals(item.background)) {
            try {
                // The catalogue points at the 1280 px version, stretched to the panel. The large
                // one is 3840 px: halved by the decoder, it lands on 1920 px exactly.
                Bitmap backdrop = decode(request(large, true, 8_000_000), 1920, 1080, false);
                return new Frame(item, fitToScreen(backdrop), null);
            } catch (IOException unavailable) {
                if (Thread.currentThread().isInterrupted()) throw unavailable;
                unavailableLarge = unavailable;
            }
        }
        try {
            Bitmap backdrop = decode(request(item.background, true, 8_000_000), 1920, 1080, false);
            return new Frame(item, fitToScreen(backdrop), null);
        } catch (IOException unavailableBackground) {
            if (Thread.currentThread().isInterrupted()) throw unavailableBackground;
            if (unavailableLarge != null) unavailableBackground.addSuppressed(unavailableLarge);
            String poster = ArtworkPolicy.posterUrl(item);
            if (poster.isEmpty() || poster.equals(item.background)) throw unavailableBackground;
            try {
                Bitmap fallback = decode(request(poster, true, 4_000_000), 800, 1200, false);
                return new Frame(item, fitToScreen(fallback), null);
            } catch (IOException unavailablePoster) {
                unavailablePoster.addSuppressed(unavailableBackground);
                throw unavailablePoster;
            }
        }
    }

    /**
     * Scales a backdrop to exactly the screen size, so the artwork covers the panel without the
     * view having to crop a smaller source, and a bigger one is never stretched.
     */
    private static Bitmap fitToScreen(Bitmap source) {
        if (source == null) return null;
        if (source.getWidth() == SCREEN_WIDTH && source.getHeight() == SCREEN_HEIGHT) return source;
        Bitmap scaled = Bitmap.createBitmap(SCREEN_WIDTH, SCREEN_HEIGHT, Bitmap.Config.RGB_565);
        android.graphics.Canvas canvas = new android.graphics.Canvas(scaled);
        android.graphics.Paint paint = new android.graphics.Paint(
                android.graphics.Paint.ANTI_ALIAS_FLAG | android.graphics.Paint.FILTER_BITMAP_FLAG);
        // Center crop: fill the screen and cut the overflow, like the view does.
        float[] t = centerCropTarget(source.getWidth(), source.getHeight(), SCREEN_WIDTH, SCREEN_HEIGHT);
        android.graphics.RectF target = new android.graphics.RectF(t[0], t[1], t[2], t[3]);
        canvas.drawBitmap(source, null, target, paint);
        if (source != scaled) source.recycle();
        return scaled;
    }

    static float[] centerCropTarget(int srcWidth, int srcHeight, int dstWidth, int dstHeight) {
        float scale = Math.max(dstWidth / (float) srcWidth, dstHeight / (float) srcHeight);
        float width = srcWidth * scale, height = srcHeight * scale;
        return new float[]{(dstWidth - width) / 2f, (dstHeight - height) / 2f,
                (dstWidth + width) / 2f, (dstHeight + height) / 2f};
    }

    static int computeInSampleSize(int outWidth, int outHeight, int reqWidth, int reqHeight) {
        // Decode a little above the target size, then scale down. A full-resolution 4K source would
        // cost 16 MB on a television that has barely 120 MB free; a 3840 px source still lands
        // exactly on 1920 px after one halving, so it stays sharp.
        int maxWidth = reqWidth + reqWidth / 3;
        int maxHeight = reqHeight + reqHeight / 3;
        int sample = 1;
        while (outWidth / sample > maxWidth || outHeight / sample > maxHeight) sample *= 2;
        return sample;
    }

    Bitmap loadLogo(ArtworkPolicy.Item item) throws IOException {
        Bitmap logo = null;
        if (ArtworkPolicy.isImageUrl(item.logo)) {
            try {
                logo = trimLogo(decode(request(item.logo, true, 4_000_000), 800, 400, true));
            } catch (IOException unavailableLogo) {
                // A missing logo must not discard a perfectly usable backdrop and text title.
                if (Thread.currentThread().isInterrupted()) throw unavailableLogo;
            }
        }
        return logo;
    }

    static ArtworkPolicy.Item parseItem(String type, JSONObject meta) {
        JSONArray values = meta.optJSONArray("genres");
        List<String> genres = new ArrayList<>();
        if (values != null) for (int n = 0; n < Math.min(4, values.length()); n++) {
            String genre = frenchGenre(values.optString(n));
            if (!genre.isEmpty() && !genres.contains(genre)) genres.add(genre);
        }
        return new ArtworkPolicy.Item(type, meta.optString("id"), meta.optString("name"),
                meta.optString("background"), meta.optString("logo"),
                String.join(" · ", genres), meta.optString("description"));
    }

    private static String frenchGenre(String genre) {
        return ArtworkPolicy.frenchGenre(genre);
    }

    void cancel() {
        http.cancel();
    }

    static Bitmap trimLogo(Bitmap logo) {
        int width = logo.getWidth(), height = logo.getHeight();
        int[] pixels = new int[width * height];
        logo.getPixels(pixels, 0, width, 0, 0, width, height);
        int[] bounds = LogoBounds.find(pixels, width, height);
        if (bounds == null) {
            logo.recycle();
            return null;
        }
        Bitmap cropped = Bitmap.createBitmap(logo, bounds[0], bounds[1], bounds[2], bounds[3]);
        // Never recycle the source here: createBitmap may alias it, and the logo bitmap is owned
        // by the image layer from here on. Recycling it crashed the next capture with
        // "Canvas: trying to use a recycled bitmap".
        return cropped;
    }

    private byte[] request(String address, boolean image, int limit) throws IOException {
        boolean permitted = image ? ArtworkPolicy.isImageUrl(address) : ArtworkPolicy.isCatalogueUrl(address);
        if (!permitted) throw new IOException("Unsupported artwork source");
        HttpSupport.Options options = HttpSupport.Options.of("Artwork")
                .deadline(12_000)
                .maxBytes(limit)
                .accept(image ? "image/*" : "application/json")
                .connectMax(4_000)
                .readMax(6_000)
                // Redirects are followed manually and every hop (including the first) must be permitted.
                .guard(url -> image ? ArtworkPolicy.isImageUrl(url) : ArtworkPolicy.isCatalogueUrl(url));
        HttpSupport.Response response = http.execute(address, options);
        if (response.status != 200) throw new IOException("Artwork HTTP " + response.status);
        String mime = response.contentType;
        if (image && (mime == null || !mime.startsWith("image/"))) throw new IOException("Not an image");
        return response.bytes;
    }

    private static Bitmap decode(byte[] bytes, int width, int height, boolean alpha) throws IOException {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
        if (options.outWidth <= 0 || options.outHeight <= 0) throw new IOException("Invalid image");
        options.inSampleSize = computeInSampleSize(options.outWidth, options.outHeight, width, height);
        options.inJustDecodeBounds = false;
        options.inPreferredConfig = alpha ? Bitmap.Config.ARGB_8888 : Bitmap.Config.RGB_565;
        Bitmap bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
        if (bitmap == null) throw new IOException("Cannot decode image");
        return bitmap;
    }
}
