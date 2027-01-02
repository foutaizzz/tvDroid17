package com.tvdroid17;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** A small RAM-only backdrop shared by the separate glass controls; never saved. */
final class FrostedControls {
    static final int CONTROL_BUTTON_TINT = 0xF00B0C08;
    /** The view draw stays on the UI thread; only the blur runs here, off the critical path. */
    private static final ExecutorService BLUR_WORKER = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "glass-blur");
        thread.setDaemon(true);
        return thread;
    });
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    // All fields below are UI-thread only; the worker touches just its capture's bitmap.
    private int captureSequence;
    private boolean captureInFlight;
    private Bitmap backdrop;
    private Bitmap previous;
    private Bitmap previousPool1, previousPool2;
    private Bitmap spare1, spare2;
    private float blend = 1f;
    private ArtworkBackdropView capturedOwner;
    private long capturedFrame = -1, capturedContent = -1;
    private int rootWidth, rootHeight;
    private final int[] origin = new int[2];
    private Canvas captureCanvas;
    private final List<Drawable> materials = new ArrayList<>();
    private int surfaceColor = 0xC91C1C1E;
    void setSurfaceColor(int color) { surfaceColor = color; invalidateMaterials(); }
    private final Paint fullPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

    void captureArtwork(ArtworkBackdropView artwork) {
        if (artwork.currentItem() == null) { clear(); return; }
        boolean newFrame = capturedOwner != artwork || capturedFrame != artwork.frameRevision();
        boolean captured = false;
        if (newFrame || capturedContent != artwork.contentRevision() || backdrop == null) {
            if (newFrame && backdrop == null && artwork.snapshotBlend() < 1f) {
                // A newly opened control centre can arrive halfway through a fade.
                // It needs both endpoints, just like the dock that was already visible.
                View outgoing = artwork.previousSnapshotSource();
                if (outgoing != null && outgoing.getWidth() > 0 && outgoing.getHeight() > 0) {
                    // Synchronous: keepAsPrevious() must copy the blurred outgoing frame.
                    captureSynchronously(outgoing);
                    keepAsPrevious();
                }
            }
            if (newFrame && backdrop != null) keepAsPrevious();
            // One capture per slide, of the artwork as it will be once the fade is over. The
            // glass then fades between the two images, exactly like the artwork itself, and
            // no view is captured on the UI thread while the fade runs.
            artwork.captureOpaque(this);
            capturedOwner = artwork;
            capturedFrame = artwork.frameRevision();
            capturedContent = artwork.contentRevision();
            captured = true;
        }
        blend = artwork.snapshotBlend();
        if (captured) invalidateMaterials();
        else {
            // Only the blend moved: repaint the glass surfaces alone. Invalidating the whole
            // window on every frame of the fade would redraw the artwork with it.
            refreshMaterials();
        }
    }

    /** Keeps the current backdrop as the first image of the glass's blend. Buffers are
     *  rotated like {@link #nextBuffer}: the renderer may still be drawing the image published
     *  a frame or two ago, so a published buffer is only reused three captures later. */
    private void keepAsPrevious() {
        if (backdrop == null) return;
        Bitmap target = previousPool2;
        previousPool2 = previousPool1;
        previousPool1 = previous;
        if (target == null || target.getWidth() != backdrop.getWidth() || target.getHeight() != backdrop.getHeight()) {
            target = Bitmap.createBitmap(backdrop.getWidth(), backdrop.getHeight(), Bitmap.Config.ARGB_8888);
        }
        new Canvas(target).drawBitmap(backdrop, 0, 0, fullPaint);
        previous = target;
    }

    /**
     * A buffer to draw the next capture into. The renderer may still be drawing the image
     * published a frame or two ago, so a capture never overwrites a buffer in use: the
     * buffers are rotated and a published one is only reused three captures later.
     */
    private Bitmap nextBuffer(int width, int height) {
        Bitmap target = spare2;
        spare2 = spare1;
        spare1 = backdrop;
        if (target == null || target.getWidth() != width || target.getHeight() != height)
            target = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        return target;
    }

    void capture(View root) {
        Bitmap target = drawCapture(root);
        if (target == null) return;
        final int sequence = ++captureSequence;
        captureInFlight = true;
        final int width = target.getWidth(), height = target.getHeight();
        BLUR_WORKER.execute(() -> {
            try {
                int[] pixels = BitmapPixels.read(target);
                GaussianBlur.blur(pixels, width, height, 3f);
                BitmapPixels.write(target, pixels);
            } catch (RuntimeException | OutOfMemoryError failed) {
                // Publish the sharp capture rather than leaving the glass flat forever.
            }
            MAIN.post(() -> {
                // A newer capture (or clear) superseded this one. The target came from the spare
                // pool and may alias a spare slot, so it is handed back to the garbage collector,
                // never recycled: recycling it crashed the next capture with "Canvas: trying to
                // use a recycled bitmap" and SIGABRT in the blur worker.
                if (sequence != captureSequence) return;
                captureInFlight = false;
                backdrop = target;
                invalidateMaterials();
            });
        });
    }

    /** Rare path, a control centre opened mid-fade: the previous frame is needed at once. */
    private void captureSynchronously(View root) {
        Bitmap target = drawCapture(root);
        if (target == null) return;
        int[] pixels = BitmapPixels.read(target);
        GaussianBlur.blur(pixels, target.getWidth(), target.getHeight(), 3f);
        BitmapPixels.write(target, pixels);
        ++captureSequence; // supersede any in-flight capture
        captureInFlight = false;
        backdrop = target;
        invalidateMaterials();
    }

    /** UI thread only: draws the view into a rotated buffer, or returns null before layout. */
    private Bitmap drawCapture(View root) {
        rootWidth = root.getWidth();
        rootHeight = root.getHeight();
        if (rootWidth == 0 || rootHeight == 0) return null;
        root.getLocationOnScreen(origin);
        // The material is already blurred over ~40 screen pixels. Quarter as many samples
        // preserve that visual radius while avoiding long UI-thread capture/blur stalls.
        int width = 240, height = Math.max(1, Math.round(width * rootHeight / (float) rootWidth));
        // The capture is drawn into another buffer: the renderer may still be drawing the
        // image published a frame ago, and drawing over it would tear the frosted surface.
        Bitmap target = nextBuffer(width, height);
        captureCanvas = new Canvas(target);
        captureCanvas.drawColor(android.graphics.Color.TRANSPARENT, android.graphics.PorterDuff.Mode.CLEAR);
        captureCanvas.scale(width / (float) rootWidth, height / (float) rootHeight);
        root.draw(captureCanvas);
        return target;
    }

    /** Repaints the glass surfaces alone, without touching the rest of the window. */
    private void refreshMaterials() {
        for (Drawable material : materials) material.invalidateSelf();
    }

    private void invalidateMaterials() {
        // Drop materials whose view is gone (a dismissed control panel): keeping them would leak
        // the whole old panel and make this loop grow on every opening.
        java.util.Iterator<Drawable> it = materials.iterator();
        while (it.hasNext()) {
            Drawable material = it.next();
            if (material instanceof Material) {
                Material m = (Material) material;
                if (m.ownerGone()) { it.remove(); continue; }
                // Invalidate up to the window root: on this TV, invalidating only the owner view
                // (or relying on the drawable callback) does not repaint views outside the grid
                // (status capsule) or inside a popup (control panel) at boot or on slide changes.
                View owner = m.ownerRef.get();
                if (owner != null) {
                    View root = owner;
                    while (root.getParent() instanceof View) root = (View) root.getParent();
                    root.invalidate();
                }
            }
            material.invalidateSelf();
        }
    }

    boolean hasBackdrop() { return backdrop != null; }

    /** True while a capture's blur has not been published: callers must not retry captures. */
    boolean capturePending() { return captureInFlight; }

    void clear() {
        ++captureSequence; // an in-flight blur must not republish a cleared backdrop
        captureInFlight = false;
        // The published bitmaps are intentionally not recycled: the render thread may
        // still be drawing them from commands queued before this clear.
        backdrop = null;
        previous = null;
        previousPool1 = previousPool2 = null;
        spare1 = spare2 = null;
        capturedOwner = null;
        capturedFrame = capturedContent = -1;
        blend = 1f;
        captureCanvas = null;
        invalidateMaterials();
    }

    Drawable material(View owner, float radius) { return material(owner, radius, surfaceColor, true); }

    Drawable material(View owner, float radius, boolean respondsToFocus) {
        return material(owner, radius, surfaceColor, respondsToFocus);
    }

    Drawable material(View owner, float radius, int tintColor) {
        return material(owner, radius, tintColor, true);
    }

    Drawable material(View owner, float radius, int tintColor, boolean respondsToFocus) {
        Drawable material = new Material(owner, radius, tintColor, respondsToFocus);
        materials.add(material);
        return material;
    }

    /**
     * Fills a surface with a sampled region of a backdrop bitmap. The shader is kept and only
     * rebound when the bitmap changes, so drawing the frosted surfaces does not allocate.
     */
    private static final class SurfaceShader {
        private final Matrix matrix = new Matrix();
        BitmapShader shader;
        private Bitmap bitmap;

        void bind(Bitmap source, Rect src, RectF dst) {
            if (shader == null || bitmap != source) {
                shader = new BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                bitmap = source;
            }
            // The local matrix of a shader maps the bitmap onto the surface, exactly like a
            // drawBitmap(bitmap, src, dst) would: canvas = scale * bitmap + offset.
            float kx = dst.width() / src.width();
            float ky = dst.height() / src.height();
            matrix.reset();
            matrix.setScale(kx, ky);
            matrix.postTranslate(dst.left - kx * src.left, dst.top - ky * src.top);
            shader.setLocalMatrix(matrix);
        }
    }

    private final class Material extends Drawable {        // Weak so a dismissed panel does not stay alive just because its material is still listed.
        private final java.lang.ref.WeakReference<View> ownerRef;
        private final float radius;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final RectF area = new RectF();
        private final Rect source = new Rect();
        private final int[] location = new int[2];
        // The rounded corners come from the geometry of the draw, not from a path clip.
        private final SurfaceShader backdropSurface = new SurfaceShader();
        private final SurfaceShader previousSurface = new SurfaceShader();
        private Shader veil;
        private boolean veilFocused;
        private float veilTop = Float.NaN, veilBottom = Float.NaN;

        private final int tintColor;
        private final boolean respondsToFocus;
        Material(View owner, float radius, int tintColor, boolean respondsToFocus) {
            this.ownerRef = new java.lang.ref.WeakReference<>(owner);
            this.radius = radius;
            this.tintColor = tintColor;
            this.respondsToFocus = respondsToFocus;
        }

        boolean ownerGone() {
            View owner = ownerRef.get();
            return owner == null || !owner.isAttachedToWindow();
        }

        @Override public void draw(Canvas canvas) {
            View owner = ownerRef.get();
            if (owner == null) return;
            area.set(getBounds());
            area.inset(0.75f, 0.75f);
            if (area.width() <= 0f || area.height() <= 0f) return;
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(null);
            if (backdrop != null && rootWidth > 0 && rootHeight > 0) {
                owner.getLocationOnScreen(location);
                float sx = backdrop.getWidth() / (float) rootWidth;
                float sy = backdrop.getHeight() / (float) rootHeight;
                source.set(Math.round((location[0] - origin[0] + area.left) * sx),
                        Math.round((location[1] - origin[1] + area.top) * sy),
                        Math.round((location[0] - origin[0] + area.right) * sx),
                        Math.round((location[1] - origin[1] + area.bottom) * sy));
                paint.setColor(0xFFFFFFFF);
                // The surface is painted as a rounded rectangle filled with a shader, instead of
                // being clipped to a rounded path: a path clip makes the renderer allocate an
                // offscreen target on every frame, which showed up as jank on this television.
                if (source.width() > 0 && source.height() > 0) {
                    if (previous != null && blend < 1f) {
                        previousSurface.bind(previous, source, area);
                        paint.setShader(previousSurface.shader);
                        canvas.drawRoundRect(area, radius, radius, paint);
                    }
                    paint.setAlpha(Math.round(255 * blend));
                    backdropSurface.bind(backdrop, source, area);
                    paint.setShader(backdropSurface.shader);
                    canvas.drawRoundRect(area, radius, radius, paint);
                    paint.setAlpha(255);
                }
            }
            paint.setShader(null);
            boolean focused = respondsToFocus && owner.isFocused();
            paint.setColor(focused ? 0xFFF1F1E9 : tintColor);
            canvas.drawRoundRect(area, radius, radius, paint);
            // The veil is cached: the same gradient was rebuilt on every frame of every
            // surface, and the band it covers is redrawn as often as the artwork animates.
            paint.setShader(veil(focused));
            canvas.drawRoundRect(area, radius, radius, paint);
            paint.setShader(null);
        }

        /** The white veil over the frosted surface, rebuilt only when its bounds or its
         *  focus state change. */
        private Shader veil(boolean focused) {
            if (veil == null || veilFocused != focused || veilTop != area.top || veilBottom != area.bottom) {
                veil = new LinearGradient(0, area.top, 0, area.bottom,
                        focused ? 0x2FFFFFFF : 0x10FFFFFF,
                        focused ? 0x12FFFFFF : 0x03FFFFFF, Shader.TileMode.CLAMP);
                veilFocused = focused;
                veilTop = area.top;
                veilBottom = area.bottom;
            }
            return veil;
        }

        @Override public boolean isStateful() { return true; }
        @Override protected boolean onStateChange(int[] state) { invalidateSelf(); return true; }
        @Override public void setAlpha(int alpha) { }
        @Override public void setColorFilter(ColorFilter filter) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
