package com.tvdroid17;

import android.animation.ObjectAnimator;
import android.graphics.Rect;
import android.view.View;
import android.view.animation.PathInterpolator;
import androidx.recyclerview.widget.RecyclerView;
import java.util.function.BooleanSupplier;

/** Dock parking, grid row scrolling and the translation that hides the dock for artwork. */
final class DockScrollController {
    private final View root;
    private final RecyclerView grid;
    private final int columns;
    private final float density;
    private final BooleanSupplier homeResumed;
    private boolean browsingApps;
    private boolean gridScrolledIntoApps;
    private ObjectAnimator dockSlide;
    private int pendingVerticalTarget = RecyclerView.NO_POSITION;
    private int pendingVerticalDirection;
    private int scrollGeneration;

    DockScrollController(View root, RecyclerView grid, int columns, float density,
            BooleanSupplier homeResumed) {
        this.root = root;
        this.grid = grid;
        this.columns = columns;
        this.density = density;
        this.homeResumed = homeResumed;
    }

    void onHomeResume() {
        scrollGeneration++;
        browsingApps = false;
    }

    void onHomePause() {
        scrollGeneration++;
        if (dockSlide != null) {
            dockSlide.cancel();
            dockSlide = null;
        }
    }

    void expectVertical(int target, int direction) {
        pendingVerticalTarget = target;
        pendingVerticalDirection = direction;
    }

    void onTileFocused(int position, View card) {
        int verticalDirection = position == pendingVerticalTarget ? pendingVerticalDirection : 0;
        if (position == pendingVerticalTarget) {
            pendingVerticalTarget = RecyclerView.NO_POSITION;
            pendingVerticalDirection = 0;
        }
        if (position < columns) {
            gridScrolledIntoApps = false;
            browsingApps = false;
            scrollDock(false);
        } else {
            browsingApps = true;
            scrollTileIntoView(card, verticalDirection);
        }
    }

    void hideDockForArtwork() {
        if (browsingApps || !homeResumed.getAsBoolean()) return;
        View first = grid.getLayoutManager() == null ? null
                : grid.getLayoutManager().findViewByPosition(0);
        if (first == null) return;
        Rect bounds = new Rect(0, 0, first.getWidth(), first.getHeight());
        grid.offsetDescendantRectToMyCoords(first, bounds);
        float distance = root.getHeight() - bounds.bottom + Math.round(48 * density);
        if (distance <= grid.getTranslationY()) return;
        slideDock(distance);
    }

    void showDock() {
        if (grid.getTranslationY() == 0f) return;
        slideDock(0f);
    }

    private void scrollDock(boolean expanded) {
        int version = ++scrollGeneration;
        // RecyclerView issues its own focus rectangle request after the focus callback.
        grid.post(() -> {
            if (version != scrollGeneration || browsingApps != expanded || !homeResumed.getAsBoolean()) return;
            RecyclerView.LayoutManager layout = grid.getLayoutManager();
            if (layout == null) return;
            View first = layout.findViewByPosition(0);
            if (first == null) return;
            grid.stopScroll();
            int desired = Math.round(6 * density) + (expanded ? 0 : grid.getPaddingTop());
            int dy = first.getTop() - desired;
            if (Math.abs(dy) > 1) grid.smoothScrollBy(0, dy,
                    new PathInterpolator(.22f, 1f, .36f, 1f), 320);
        });
    }

    private void scrollTileIntoView(View card, int verticalDirection) {
        int version = ++scrollGeneration;
        grid.post(() -> {
            if (version != scrollGeneration || !browsingApps || !homeResumed.getAsBoolean() || !card.hasFocus()) return;
            grid.stopScroll();
            int dy;
            if (verticalDirection < 0 && gridScrolledIntoApps && grid.canScrollVertically(-1)) {
                dy = -grid.getResources().getDimensionPixelSize(R.dimen.tile_row_height);
            } else {
                View item = (View) card.getParent();
                float pad = card.getHeight() * (AppAdapter.FOCUS_SCALE - 1f) / 2f;
                float top = item.getTop() + card.getTop() - pad;
                float bottom = item.getTop() + card.getTop() + card.getHeight() + pad;
                int viewportTop = Math.round(6 * density);
                int viewportBottom = grid.getHeight() - grid.getPaddingBottom();
                dy = bottom > viewportBottom ? Math.round(bottom - viewportBottom)
                        : top < viewportTop ? Math.round(top - viewportTop) : 0;
            }
            if (dy > 1) gridScrolledIntoApps = true;
            if (Math.abs(dy) > 1) grid.smoothScrollBy(0, dy,
                    new PathInterpolator(.22f, 1f, .36f, 1f), 260);
        });
    }

    private void slideDock(float distance) {
        if (dockSlide != null) dockSlide.cancel();
        dockSlide = ObjectAnimator.ofFloat(grid, View.TRANSLATION_Y, grid.getTranslationY(), distance);
        dockSlide.setDuration(320);
        dockSlide.setInterpolator(new PathInterpolator(.22f, 1f, .36f, 1f));
        dockSlide.start();
    }
}
