package com.tvdroid17;

import android.app.Activity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

/** Genres, summary visibility and placement below the current artwork branding. */
final class ArtworkDetailsController {
    private final Activity activity;
    private final View root;
    private final ArtworkBackdropView artworkView;
    private final View target;
    private final View details;
    private final TextView genres;
    private final SummaryScrollView summary;
    private final TrailerController trailer;
    private final Runnable focusFallback;
    private final Runnable pendingFocus;
    private final float density;
    private long frameRevision = -1;

    ArtworkDetailsController(Activity activity, View root, ArtworkBackdropView artworkView,
            View target, View details, TrailerController trailer,
            Runnable focusFallback, Runnable pendingFocus) {
        this.activity = activity;
        this.root = root;
        this.artworkView = artworkView;
        this.target = target;
        this.details = details;
        this.genres = activity.findViewById(R.id.artworkGenres);
        this.summary = activity.findViewById(R.id.summaryScroll);
        this.trailer = trailer;
        this.focusFallback = focusFallback;
        this.pendingFocus = pendingFocus;
        density = activity.getResources().getDisplayMetrics().density;
    }

    void update() {
        boolean hadFocus = target.hasFocus();
        ArtworkPolicy.Item item = artworkView.currentItem();
        boolean available = ArtworkPolicy.hasDetail(item);
        boolean controlsVisible = artworkView.controlsVisible();
        long currentFrame = artworkView.frameRevision();
        boolean newFrame = currentFrame != frameRevision;
        if (newFrame) {
            frameRevision = currentFrame;
            details.animate().cancel();
            details.setAlpha(0f);
            details.animate().alpha(1f).setDuration(ArtworkBackdropView.SLIDE_TRANSITION_MS).start();
            if (available) trailer.prepareLookup(item);
            if (hadFocus) trailer.beginFocus();
        } else if (details.getAlpha() < 1f) {
            details.animate().cancel();
            details.animate().alpha(1f).setDuration(ArtworkBackdropView.SLIDE_TRANSITION_MS).start();
        }
        details.setVisibility(hadFocus && !controlsVisible ? View.VISIBLE : View.INVISIBLE);
        target.setVisibility(available ? (controlsVisible ? View.INVISIBLE : View.VISIBLE) : View.GONE);
        target.setFocusable(available && !controlsVisible);
        if (controlsVisible) details.setVisibility(View.INVISIBLE);
        if (available) target.setContentDescription(item.title);
        else if (hadFocus) focusFallback.run();
        if (!available) return;

        String type = "series".equals(item.type) ? activity.getString(R.string.series)
                : activity.getString(R.string.movie);
        genres.setText(item.genres.isEmpty() ? type
                : activity.getString(R.string.artwork_genres_format, type, item.genres));
        TextView description = activity.findViewById(R.id.artworkDescription);
        boolean newDescription = !description.getText().toString().equals(item.description);
        description.setText(item.description);
        boolean hideUntilLocalized = artworkView.isDescriptionPending(item);
        description.setVisibility(item.description.isEmpty() || hideUntilLocalized ? View.GONE : View.VISIBLE);
        summary.setVisibility(item.description.isEmpty() || hideUntilLocalized ? View.GONE : View.VISIBLE);
        if (newDescription) summary.scrollTo(0, 0);
        placeDetailsBlock(item);
        pendingFocus.run();
    }

    /** Replaces the block after the branding bounds change, without altering its geometry. */
    void placeDetailsBlock(ArtworkPolicy.Item item) {
        artworkView.post(() -> {
            if (artworkView.currentItem() != item) return;
            FrameLayout.LayoutParams box = (FrameLayout.LayoutParams) target.getLayoutParams();
            box.topMargin = artworkView.titleBottom() + Math.round(14 * density);
            target.setLayoutParams(box);
            summary.setMaximumHeight((int) (root.getHeight() * .82f)
                    - box.topMargin - genres.getMeasuredHeight() - Math.round(56 * density));
        });
    }
}
