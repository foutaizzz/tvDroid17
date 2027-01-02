package com.tvdroid17;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Two transient image layers crossfade as a unit, including the top-left logo/title. */
public class ArtworkBackdropView extends FrameLayout {
    private static final long ARTWORK_FADE_MS = 600L;
    /**
     * The slide transition is one gesture: the artwork, the logo and title, and the genre,
     * description and watch button blocks all fade over the same duration, manual navigation
     * and the first slide included.
     */
    static final long SLIDE_TRANSITION_MS = 600L;
    private static final long BACKDROP_BLUR_FADE_MS = 300L;
    private final Layer[] layers = new Layer[2];
    private int front = -1;
    private int transition;
    private ArtworkPolicy.Item item;
    private Runnable changed;
    private Runnable visualChanged;
    private Runnable dockVisualChanged;
    private boolean selected;
    private boolean logoPending;
    private boolean controlsVisible;
    private boolean descriptionPending;
    private boolean backdropBlurred;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService blurWorker = Executors.newSingleThreadExecutor();
    private boolean closed;
    private Layer pendingShowLayer, pendingShowOldLayer;
    private CinemetaClient.Frame pendingShowFrame;
    private int pendingShowVersion, pendingShowNext;
    private boolean pendingShowDescription;
    private long frameRevision, contentRevision;

    public ArtworkBackdropView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setFocusable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        for (int i = 0; i < layers.length; i++) {
            layers[i] = new Layer(context);
            addView(layers[i], new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        }
    }

    void show(CinemetaClient.Frame artwork) {
        show(artwork, false);
    }

    /** Shows a slide: the artwork, the logo and title and the details block fade together. */
    void show(CinemetaClient.Frame artwork, boolean descriptionPending) {
        clearPendingShow();
        int version = ++transition;
        Layer old = front < 0 ? null : layers[front];
        int next = front == 0 ? 1 : 0;
        Layer incoming = layers[next];
        incoming.clear();
        incoming.originalBackground = artwork.background;
        incoming.picture.setImageBitmap(incoming.originalBackground);
        incoming.picture.setScaleX(selected ? 1.035f : 1f);
        incoming.picture.setScaleY(selected ? 1.035f : 1f);
        incoming.blurredPicture.setScaleX(selected ? 1.035f : 1f);
        incoming.blurredPicture.setScaleY(selected ? 1.035f : 1f);
        incoming.detailsShade.setAlpha(selected ? 1f : 0f);
        if (artwork.logo != null) {
            incoming.logo.setImageBitmap(artwork.logo);
            incoming.hasLogo = true;
            incoming.hasTitle = false;
            incoming.logo.setVisibility(VISIBLE);
            incoming.title.setVisibility(GONE);
            sizeLogo(incoming.logo, artwork.logo);
        } else {
            incoming.logo.setVisibility(GONE);
            incoming.title.setText(artwork.title);
            incoming.hasLogo = false;
            incoming.hasTitle = !artwork.logoPending;
            incoming.title.setVisibility(artwork.logoPending ? INVISIBLE : VISIBLE);
        }
        if (backdropBlurred && incoming.blurredBackground == null) {
            incoming.applyBrandingVisibility(true);
            pendingShowLayer = incoming;
            pendingShowOldLayer = old;
            pendingShowFrame = artwork;
            pendingShowVersion = version;
            pendingShowNext = next;
            pendingShowDescription = descriptionPending;
            requestBlur(incoming);
            return;
        }
        applyBlurMode(incoming);
        finishShow(artwork, descriptionPending, incoming, old, version, next);
    }

    private void finishShow(CinemetaClient.Frame artwork, boolean descriptionPending,
                            Layer incoming, Layer old, int version, int next) {
        if (version != transition) return;
        if (backdropBlurred && incoming.blurredBackground != null) {
            incoming.blurredPicture.setImageBitmap(incoming.blurredBackground);
            incoming.blurredPicture.setAlpha(1f);
            incoming.blurredPicture.setVisibility(VISIBLE);
            incoming.applyBrandingVisibility(true);
        }
        if (old != null) {
            old.animate().cancel();
            old.setAlpha(1f);
        }
        incoming.bringToFront();
        incoming.setVisibility(VISIBLE);
        incoming.setAlpha(0f);
        // The old layer stays under the new one during the crossfade.
        incoming.animate().alpha(1f).withLayer().setDuration(ARTWORK_FADE_MS)
                .setInterpolator(new DecelerateInterpolator(1.3f))
                .setUpdateListener(animation -> notifyVisualChangedThrottled())
                .withEndAction(() -> {
                    if (transition == version && old != null) old.clear();
                    notifyVisualChanged();
                }).start();
        // The logo and title fade with the artwork, over the same duration.
        incoming.fadeBrandingIn(ARTWORK_FADE_MS);
        front = next;
        item = artwork.item;
        // The summary may already have arrived while the artwork was being blurred: the slide
        // is then published with it, and the block does not wait for it.
        this.descriptionPending = descriptionPending && !artwork.item.summarySettled;
        frameRevision++;
        contentRevision++;
        logoPending = artwork.logoPending;
        if (changed != null) changed.run();
        notifyVisualChanged();
    }

    private void clearPendingShow() {
        pendingShowLayer = null;
        pendingShowOldLayer = null;
        pendingShowFrame = null;
    }

    private void finishPendingShow(boolean useBlur) {
        Layer incoming = pendingShowLayer;
        if (incoming == null) return;
        Layer old = pendingShowOldLayer;
        CinemetaClient.Frame artwork = pendingShowFrame;
        int version = pendingShowVersion, next = pendingShowNext;
        boolean description = pendingShowDescription;
        clearPendingShow();
        if (!useBlur) applyBlurMode(incoming);
        finishShow(artwork, description, incoming, old, version, next);
    }

    ArtworkPolicy.Item currentItem() { return item; }

    /**
     * Captures the incoming artwork for the frosted glass, without its fade alpha: the glass
     * blends two still images, so it needs the slide as it will be, not half faded.
     */
    void captureOpaque(FrostedControls glass) {
        Layer layer = front < 0 ? null : layers[front];
        if (layer == null) return;
        float alpha = layer.getAlpha();
        if (alpha < 1f) layer.setAlpha(1f);
        try { glass.capture(layer); }
        finally { if (alpha < 1f) layer.setAlpha(alpha); }
    }

    void updateDescription(ArtworkPolicy.Item expected, String description) {
        if (expected == null || description == null) return;
        if (!description.trim().isEmpty()) expected.description = description;
        // The summary is kept on the item itself: while the user browses the grid, the
        // artwork is blurred and the slide is only published once the blur is ready. The
        // French summary often arrives before that, and must not be lost.
        expected.summarySettled = true;
        if (item != expected) return;
        descriptionPending = false;
        contentRevision++;
        if (changed != null) changed.run();
    }

    boolean isDescriptionPending(ArtworkPolicy.Item expected) {
        return item == expected && descriptionPending && !expected.summarySettled;
    }

    long frameRevision() { return frameRevision; }
    long contentRevision() { return contentRevision; }
    View snapshotSource() { return front < 0 ? this : layers[front]; }
    View previousSnapshotSource() {
        if (front < 0) return null;
        Layer previous = layers[1 - front];
        return previous.getVisibility() == VISIBLE && previous.picture.getDrawable() != null ? previous : null;
    }
    float snapshotBlend() { return front < 0 ? 1f : layers[front].getAlpha(); }

    boolean controlsVisible() { return controlsVisible; }

    void prepareTrailer(String videoId, TrailerWebView.Listener listener) {
        if (front < 0 || videoId == null) return;
        Layer layer = layers[front];
        layer.removeTrailer();
        TrailerWebView trailer = new TrailerWebView(getContext(), videoId, listener);
        layer.trailer = trailer;
        int index = Math.max(1, layer.getChildCount() - 2);
        layer.addView(trailer, index, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        // Keep the hardware video surface out of composition until the first frame is ready.
        // Animating WebView alpha can leave stale decoder tiles at the top edge on Android TV.
        trailer.setVisibility(INVISIBLE);
    }

    void startTrailer() {
        if (front < 0) return;
        TrailerWebView trailer = layers[front].trailer;
        if (trailer != null) trailer.startPlayback();
    }

    void revealTrailer() {
        if (front < 0) return;
        TrailerWebView trailer = layers[front].trailer;
        if (trailer != null) {
            trailer.setAlpha(1f);
            trailer.setVisibility(VISIBLE);
        }
    }

    void fadeOutTrailer(Runnable finished) {
        if (front < 0) { if (finished != null) finished.run(); return; }
        Layer layer = layers[front];
        TrailerWebView trailer = layer.trailer;
        if (trailer == null) { if (finished != null) finished.run(); return; }
        trailer.animate().cancel();
        trailer.animate().alpha(0f).setDuration(350).withEndAction(() -> {
            if (layer.trailer == trailer) layer.removeTrailer();
            if (finished != null) finished.run();
        }).start();
    }

    void stopTrailer() {
        if (front >= 0) layers[front].removeTrailer();
    }

    void setTopTitleVisible(boolean visible, long duration) {
        if (front < 0) return;
        Layer layer = layers[front];
        float alpha = visible ? 1f : 0f;
        layer.logo.animate().cancel();
        layer.title.animate().cancel();
        layer.logo.animate().alpha(alpha).setDuration(duration).start();
        layer.title.animate().alpha(alpha).setDuration(duration).start();
    }

    void setControlsVisible(boolean visible) {
        controlsVisible = visible;
        if (changed != null) changed.run();
    }

    void updateLogo(ArtworkPolicy.Item expected, Bitmap logo) {
        if (front < 0 || item != expected) return;
        logoPending = false;
        contentRevision++;
        Layer layer = layers[front];
        if (logo != null) {
            sizeLogo(layer.logo, logo);
            layer.logo.setImageBitmap(logo);
            layer.hasLogo = true;
            layer.hasTitle = false;
        } else {
            layer.hasLogo = false;
            layer.hasTitle = true;
        }
        layer.applyBrandingVisibility(backdropBlurred);
        // A logo that arrives after the slide started fades in over the same duration.
        if (!backdropBlurred) layer.fadeBrandingIn(SLIDE_TRANSITION_MS);
        if (changed != null) changed.run();
        notifyVisualChanged();
    }

    void resolvePendingTitle() {
        // If a cancelled first-logo request cannot be replaced, retain a readable title.
        if (logoPending && item != null) updateLogo(item, null);
    }

    private void sizeLogo(ImageView view, Bitmap bitmap) {
        LayoutParams box = (LayoutParams) view.getLayoutParams();
        box.height = Math.max(1, Math.min(dp(110), Math.round(dp(230) * (float) bitmap.getHeight() / bitmap.getWidth())));
        view.setLayoutParams(box);
    }

    int titleBottom() {
        if (front < 0) return dp(154);
        Layer layer = layers[front];
        // The branding can be hidden while the backdrop is blurred: the logo is then measured
        // from its layout, and the title keeps its bounds, so the details block stays below
        // the title instead of jumping.
        if (layer.hasLogo) {
            android.view.ViewGroup.LayoutParams box = layer.logo.getLayoutParams();
            int height = box.height > 0 ? box.height : layer.logo.getHeight();
            return dp(36) + Math.max(1, height);
        }
        int bottom = layer.title.getBottom();
        return bottom > 0 ? bottom : dp(146);
    }

    void setArtworkChangedListener(Runnable listener) { changed = listener; }

    void setVisualChangedListener(Runnable listener) { visualChanged = listener; }
    void setDockVisualChangedListener(Runnable listener) { dockVisualChanged = listener; }

    private long lastFrameNotify;
    /**
     * The frosted glass follows the artwork's fade, so it has to be repainted while the fade
     * runs. Every other frame is enough for a blurred surface, and it halves the price of
     * redrawing the dock band on this television.
     */
    private void notifyVisualChangedThrottled() {
        long now = SystemClock.uptimeMillis();
        if (now - lastFrameNotify < 32) return;
        lastFrameNotify = now;
        notifyVisualChanged();
    }

    private long lastGlassNotify;
    /**
     * The frosted glass shows a copy of the artwork behind it. When the backdrop blurs, the
     * glass has to be captured again, or it keeps showing the sharp artwork for a whole slide
     * while the screen behind it is blurred. Capturing a view costs a few frames on the UI
     * thread, so the glass is recaptured three times over the 300 ms fade: enough to follow
     * the blur without stuttering the move of the focus.
     */
    private void notifyGlassChanged() {
        contentRevision++;
        long now = SystemClock.uptimeMillis();
        if (now - lastGlassNotify < 100) return;
        lastGlassNotify = now;
        notifyVisualChanged();
    }

    private void notifyVisualChanged() {
        if (dockVisualChanged != null) dockVisualChanged.run();
        if (visualChanged != null) visualChanged.run();
    }

    void setArtworkSelected(boolean selected) {
        this.selected = selected;
        if (front < 0) return;
        contentRevision++;
        if (selected) {
            // Settle a crossfade before the user can open its associated title.
            ++transition;
            layers[front].animate().cancel();
            layers[front].setAlpha(1f);
            layers[1 - front].clear();
        }
        for (Layer layer : layers) {
            layer.detailsShade.animate().cancel();
            layer.detailsShade.animate().alpha(selected ? 1f : 0f).setDuration(180).start();
            layer.picture.animate().cancel();
            layer.picture.animate().scaleX(selected ? 1.035f : 1f).scaleY(selected ? 1.035f : 1f)
                    .setDuration(220).setUpdateListener(animation -> notifyVisualChangedThrottled())
                    .withEndAction(() -> {
                        if (front >= 0 && layers[front] == layer) {
                            contentRevision++;
                            notifyVisualChanged();
                        }
                    })
                    .setInterpolator(new DecelerateInterpolator()).start();
            // Direct scale, no cancellation: cancelling blurredPicture's shared animator kills any
            // blur crossfade in flight and drops its end action, which is what syncs the frosted
            // glass with the artwork. The zoom applied instantly is imperceptible on a fullscreen
            // blurred backdrop.
            layer.blurredPicture.setScaleX(selected ? 1.035f : 1f);
            layer.blurredPicture.setScaleY(selected ? 1.035f : 1f);
        }
    }

    /** Blur only the backdrop while browsing app tiles; the logo and title are hidden. */
    void setBackdropBlurred(boolean blurred) {
        if (backdropBlurred == blurred) return;
        backdropBlurred = blurred;
        for (Layer layer : layers) {
            if (layer.getVisibility() == VISIBLE && layer.originalBackground != null)
                applyBlurMode(layer);
        }
        if (!blurred && pendingShowLayer != null) finishPendingShow(false);
        contentRevision++;
        notifyVisualChanged();
    }

    private void applyBlurMode(Layer layer) {
        if (!backdropBlurred) {
            layer.picture.setImageBitmap(layer.originalBackground);
            // The branding fades back in over the same duration as the blur, so the
            // sharp picture returns as one gesture instead of the text popping first.
            if (layer.hasLogo) {
                layer.logo.setVisibility(VISIBLE);
                layer.title.setVisibility(INVISIBLE);
            } else if (layer.hasTitle) {
                layer.title.setVisibility(VISIBLE);
                layer.logo.setVisibility(INVISIBLE);
            }
            layer.fadeBrandingIn(BACKDROP_BLUR_FADE_MS);
            layer.fadeBlurTo(false);
            return;
        }
        layer.fadeBrandingOut(BACKDROP_BLUR_FADE_MS);
        if (layer.blurredBackground != null) layer.fadeBlurTo(true);
        else requestBlur(layer);
    }

    private void requestBlur(Layer layer) {
        if (closed || layer.originalBackground == null || layer.blurring) return;
        layer.blurring = true;
        Bitmap source = layer.originalBackground;
        long version = ++layer.blurVersion;
        try {
            blurWorker.execute(() -> {
                Bitmap result = null;
                try { result = blurBackdrop(source); }
                catch (RuntimeException unsupported) {
                    android.util.Log.w("TvHomeArtwork", "Backdrop blur unavailable", unsupported);
                }
                Bitmap blurred = result;
                main.post(() -> {
                    if (closed || version != layer.blurVersion || layer.originalBackground != source) {
                        if (blurred != null && !blurred.isRecycled()) blurred.recycle();
                        layer.blurring = false;   // symmetric with the success path
                        return;
                    }
                    layer.blurring = false;
                    if (blurred != null) {
                        layer.blurredBackground = blurred;
                        if (pendingShowLayer == layer && backdropBlurred) {
                            finishPendingShow(true);
                        } else if (backdropBlurred && layer.getVisibility() == VISIBLE) {
                            layer.fadeBlurTo(true);
                        }
                    } else if (pendingShowLayer == layer) {
                        // Keep the previous slide (or black at startup) instead of exposing a
                        // sharp frame while the requested blur could not be produced.
                        clearPendingShow();
                    }
                    contentRevision++;
                    notifyVisualChanged();
                });
            });
        } catch (java.util.concurrent.RejectedExecutionException rejected) {
            layer.blurring = false;
        }
    }

    private Bitmap blurBackdrop(Bitmap source) {
        int width = Math.min(320, source.getWidth());
        int height = Math.max(1, Math.round(width * source.getHeight() / (float) source.getWidth()));
        Bitmap small = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(small);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        canvas.drawBitmap(source, null, new Rect(0, 0, width, height), paint);
        int[] pixels = BitmapPixels.read(small);
        GaussianBlur.blur(pixels, width, height, 25f);
        BitmapPixels.write(small, pixels);
        return small;
    }

    void close() {
        closed = true;
        blurWorker.shutdownNow();
    }

    void clear() {
        ++transition;
        for (Layer layer : layers) layer.clear();
        front = -1;
        item = null;
        descriptionPending = false;
        if (changed != null) changed.run();
        selected = false;
        notifyVisualChanged();
    }

    private final class Layer extends FrameLayout {
        final ImageView picture, blurredPicture, logo;
        final TextView title;
        final View detailsShade;
        TrailerWebView trailer;

        Layer(Context context) {
            super(context);
            picture = new ImageView(context);
            picture.setScaleType(ImageView.ScaleType.CENTER_CROP);
            addView(picture, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

            blurredPicture = new ImageView(context);
            blurredPicture.setScaleType(ImageView.ScaleType.CENTER_CROP);
            blurredPicture.setAlpha(0f);
            blurredPicture.setVisibility(GONE);
            addView(blurredPicture, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

            View bottomShade = new View(context);
            bottomShade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0x00000000, 0x00000000, 0x08000000, 0x30000000}));
            addView(bottomShade, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

            View titleShade = new View(context);
            GradientDrawable shade = new GradientDrawable();
            shade.setGradientType(GradientDrawable.RADIAL_GRADIENT);
            shade.setGradientCenter(0f, 0f);
            shade.setGradientRadius(dp(450));
            shade.setColors(new int[]{0x66000000, 0x00000000});
            titleShade.setBackground(shade);
            addView(titleShade, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

            detailsShade = new View(context);
            detailsShade.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                    new int[]{0xA6000000, 0x47000000, 0x00000000}));
            detailsShade.setAlpha(0f);
            addView(detailsShade, new LayoutParams(dp(550), LayoutParams.MATCH_PARENT));

            logo = new ImageView(context);
            logo.setScaleType(ImageView.ScaleType.FIT_START);
            LayoutParams logoBox = new LayoutParams(dp(230), dp(110), Gravity.TOP | Gravity.START);
            logoBox.setMargins(dp(40), dp(36), 0, 0);
            addView(logo, logoBox);

            title = new TextView(context);
            title.setTextColor(Color.WHITE);
            title.setTextSize(34);
            title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            title.setMaxLines(3);
            title.setIncludeFontPadding(false);
            title.setShadowLayer(dp(4), 0, dp(1), 0x66000000);
            LayoutParams titleBox = new LayoutParams(dp(380), LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.START);
            titleBox.setMargins(dp(40), dp(36), 0, 0);
            addView(title, titleBox);
            OnLayoutChangeListener placeDetails = (v, l, t, r, b, ol, ot, or, ob) -> {
                if (item != null && front >= 0 && layers[front] == this && (b != ob || t != ot)) {
                    contentRevision++;
                    if (changed != null) changed.run();
                    notifyVisualChanged();
                }
            };
            logo.addOnLayoutChangeListener(placeDetails);
            title.addOnLayoutChangeListener(placeDetails);
            clear();
        }

        void clear() {
            blurVersion++;
            blurring = false;
            originalBackground = null;
            blurredBackground = null;
            hasLogo = hasTitle = false;
            animate().cancel();
            picture.animate().cancel();
            blurredPicture.animate().cancel();
            detailsShade.animate().cancel();
            logo.animate().cancel();
            title.animate().cancel();
            removeTrailer();
            detailsShade.setAlpha(0f);
            logo.setAlpha(1f);
            title.setAlpha(1f);
            picture.setScaleX(1f);
            picture.setScaleY(1f);
            blurredPicture.setScaleX(1f);
            blurredPicture.setScaleY(1f);
            blurredPicture.setAlpha(0f);
            blurredPicture.setVisibility(GONE);
            setVisibility(GONE);
            setAlpha(0f);
            picture.setImageDrawable(null);
            blurredPicture.setImageDrawable(null);
            logo.setImageDrawable(null);
            title.setText(null);
        }

        Bitmap originalBackground, blurredBackground;
        long blurVersion;
        boolean blurring, hasLogo, hasTitle;

        void applyBrandingVisibility(boolean hidden) {
            // INVISIBLE and not GONE: the views keep their bounds, and the details block
            // stays where it belongs when the branding comes back.
            logo.setVisibility(!hidden && hasLogo ? VISIBLE : INVISIBLE);
            title.setVisibility(!hidden && hasTitle ? VISIBLE : INVISIBLE);
        }

        /**
         * The logo and title of the incoming slide fade in with the artwork, so the whole
         * slide changes in one gesture. The outgoing one simply goes: it is covered by the
         * incoming layer.
         */
        void fadeBrandingIn(long duration) {
            if (!hasLogo && !hasTitle) return;
            logo.animate().cancel();
            title.animate().cancel();
            logo.setAlpha(hasLogo ? 0f : 1f);
            title.setAlpha(hasTitle ? 0f : 1f);
            if (hasLogo) logo.animate().alpha(1f).setDuration(duration).start();
            if (hasTitle) title.animate().alpha(1f).setDuration(duration).start();
        }

        /**
         * Fades the logo/title out, in sync with the backdrop blur. Cancelling an in-flight
         * fade (by the counterpart) also cancels the visibility flip, so a fast dock ↔ grid
         * toggle never leaves a branding view stuck invisible or translucent.
         */
        void fadeBrandingOut(long duration) {
            if (!hasLogo && !hasTitle) return;
            logo.animate().cancel();
            title.animate().cancel();
            if (hasLogo) logo.animate().alpha(0f).setDuration(duration)
                    .withEndAction(() -> { if (backdropBlurred) logo.setVisibility(INVISIBLE); })
                    .start();
            if (hasTitle) title.animate().alpha(0f).setDuration(duration)
                    .withEndAction(() -> { if (backdropBlurred) title.setVisibility(INVISIBLE); })
                    .start();
        }

        void fadeBlurTo(boolean blurred) {
            blurredPicture.animate().cancel();
            if (blurred) {
                if (blurredBackground == null) return;
                blurredPicture.setImageBitmap(blurredBackground);
                blurredPicture.setVisibility(VISIBLE);
                blurredPicture.animate().alpha(1f).withLayer().setDuration(BACKDROP_BLUR_FADE_MS)
                        .setInterpolator(new AccelerateDecelerateInterpolator())
                        .setUpdateListener(animation -> notifyGlassChanged())
                        .withEndAction(() -> {
                            contentRevision++;
                            notifyVisualChanged();
                        }).start();
            } else if (blurredPicture.getVisibility() == VISIBLE) {
                blurredPicture.animate().alpha(0f).withLayer().setDuration(BACKDROP_BLUR_FADE_MS)
                        .setInterpolator(new AccelerateDecelerateInterpolator())
                        .setUpdateListener(animation -> notifyGlassChanged())
                        .withEndAction(() -> {
                            if (!backdropBlurred) blurredPicture.setVisibility(GONE);
                            contentRevision++;
                            notifyVisualChanged();
                        }).start();
            }
        }

        void removeTrailer() {
            TrailerWebView current = trailer;
            trailer = null;
            if (current != null) {
                current.animate().cancel();
                removeView(current);
                current.release();
            }
        }
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
