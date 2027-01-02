package com.tvdroid17;

import android.app.Activity;
import android.animation.ObjectAnimator;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.BroadcastReceiver;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.AnimationUtils;
import android.view.animation.LayoutAnimationController;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;


/**
 * tvOS style home with a pinned dock, app grid and local tile focus scaling.
 */
public class MainActivity extends Activity implements AppAdapter.TileListener {
    static final String EXTRA_OPEN_INPUTS = "com.tvdroid17.OPEN_INPUTS";
    private static java.lang.ref.WeakReference<MainActivity> foreground = new java.lang.ref.WeakReference<>(null);
    static boolean toggleForegroundControls() {
        MainActivity home = foreground.get();
        if (home == null || !home.homeResumed) return false;
        home.runOnUiThread(home::toggleControlPanel);
        return true;
    }
    static boolean toggleForegroundInputs() {
        MainActivity home = foreground.get();
        if (home == null || !home.homeResumed) return false;
        home.runOnUiThread(home::toggleInputs);
        return true;
    }

    /** Tiles per row and dock slots (res/values/config.xml, columns). Set in onCreate. */
    static int COLUMNS = 4;

    private AppAdapter adapter;
    private RecyclerView grid;
    private FrameLayout root;
    private DockDecoration dockDecoration;
    private ArtworkSlideshow artworkSlideshow;
    private ArtworkBackdropView artworkView;
    private View artworkTarget;
    private View artworkDetails;
    private View startupCover;
    private TrailerController trailerController;
    private ArtworkDetailsController detailsController;
    private DockScrollController dockScroll;
    private int pendingArtworkFocus = RecyclerView.NO_POSITION;
    private boolean homeResumed;
    private final BroadcastReceiver packagesChanged = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            adapter.invalidatePackage(intent.getData() == null ? null : intent.getData().getSchemeSpecificPart());
            if (!homeResumed) return;
            View focused = getCurrentFocus();
            boolean onTile = focused != null && focused.getId() == R.id.card;
            String key = lastFocusedKey;
            int slot = lastFocused;
            // The package query and drawable loads stay off the UI thread; refocus once applied.
            adapter.reloadAsync(changed -> {
                if (!changed || !homeResumed || !onTile) return;
                grid.post(() -> {
                    int position = adapter.positionOf(key);
                    focusTile(position >= 0 ? position : slot);
                });
            });
        }
    };
    private ControlPanel controlPanel;
    private InputsPanel inputsPanel;
    private Drawable controlButtonMaterial;
    /** The white circle behind the top-bar icon; the frosted one uses the same inset. */
    private Drawable controlButtonWhite;
    /** Margin left around the top-bar icon, so the circle stays slightly smaller than the button. */
    private static final float CONTROL_BUTTON_INSET_DP = 1.5f;
    private boolean controlPanelOpen;
    private StatusBarController statusBar;
    // Static so they survive the activity being destroyed while another app is open (low-memory TVs,
    // or Developer options → "Don't keep activities"); they only reset when the process dies.
    private static int lastFocused = 0;
    /** App of the last focused tile, so focus follows it when the app list changes. */
    private static String lastFocusedKey;
    private float density;
    /** Move mode (long press on a tile): position of the tile being moved, or NO_POSITION. */
    private int editingPosition = RecyclerView.NO_POSITION;
    /** Order snapshot taken when move mode starts, restored on cancel (Back). */
    private java.util.List<String> editingBackup;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable startupCoverFallback = this::revealStartupFallback;
    private boolean startupNetworkSeen;
    private boolean coldStartRebindScheduled;
    private ProgressBar startupProgress;
    private ObjectAnimator startupProgressAnimator;
    /** Loading screen gate: only a cold start and an exit from standby show it. */
    private boolean firstResumeDone;
    private boolean screenOffPending;
    private final BroadcastReceiver screenReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                screenOffPending = true;
            } else if (Intent.ACTION_SCREEN_ON.equals(action) && homeResumed) {
                // This firmware can keep Home resumed through standby: no onPause/onResume
                // cycle happens, so run the exit-loading flow directly and reload the artwork
                // to drive the reveal like any other resume.
                screenOffPending = false;
                android.util.Log.d("TvHomeStartup", "screen on while resumed: exit-standby loading");
                startupCover.animate().cancel();
                startupCover.setAlpha(1f);
                startupCover.setVisibility(View.VISIBLE);
                boolean online = statusBar.hasInternet();
                artworkSlideshow.resume(online);
                handler.removeCallbacks(startupCoverFallback);
                long fallbackMs = StartupPolicy.fallbackDelayMs(online || !startupNetworkSeen);
                handler.postDelayed(startupCoverFallback, fallbackMs);
                startStartupLoading(true, fallbackMs);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        density = getResources().getDisplayMetrics().density;
        COLUMNS = Math.max(1, getResources().getInteger(R.integer.columns));

        root = findViewById(R.id.root);
        disableSoundEffects(root);
        artworkView = findViewById(R.id.artwork);
        startupCover = findViewById(R.id.startupCover);
        startupProgress = findViewById(R.id.startupProgress);
        artworkSlideshow = new ArtworkSlideshow(artworkView);
        artworkTarget = findViewById(R.id.artworkTarget);
        artworkDetails = findViewById(R.id.artworkDetails);
        artworkView.setArtworkChangedListener(() -> {
            detailsController.update();
            // ArtworkSlideshow only commits a frame after its background and logo (or text
            // fallback) are ready. Reveal the artwork and launcher chrome in the same draw.
            if (artworkView.currentItem() != null) revealStartupContent();
        });
        artworkTarget.setOnFocusChangeListener((v, focused) -> {
            // The grid's own animation is cancelled first: the dock slide below uses it.
            grid.animate().cancel();
            grid.setAlpha(1f);
            if (focused) findViewById(R.id.summaryScroll).scrollTo(0, 0);
            if (focused) artworkView.setBackdropBlurred(false);
            if (focused) {
                // The backdrop is no longer blurred: the title is back, and the details block
                // is placed below it again.
                ArtworkPolicy.Item item = artworkView.currentItem();
                if (item != null) detailsController.placeDetailsBlock(item);
            }
            if (focused) trailerController.beginFocus();
            else trailerController.clearFocus();
            if (focused) dockScroll.hideDockForArtwork();
            else dockScroll.showDock();
            artworkSlideshow.setHeld(focused);
            artworkView.setArtworkSelected(focused);
            // The details block is shown when the artwork is selected and the control panel is
            // closed; the same rule is applied by updateArtworkTarget when the panel moves.
            artworkDetails.setVisibility(focused && !artworkView.controlsVisible()
                    ? View.VISIBLE : View.INVISIBLE);
            artworkTarget.setAlpha(1f);
            artworkDetails.setAlpha(1f);
        });
        artworkTarget.setOnKeyListener((v, key, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (key == KeyEvent.KEYCODE_DPAD_CENTER || key == KeyEvent.KEYCODE_ENTER) {
                // No streaming app is wired to the artwork any more: the button does nothing.
                return true;
            }
            if (key == KeyEvent.KEYCODE_DPAD_UP) {
                if (((SummaryScrollView) findViewById(R.id.summaryScroll)).moveReadingPosition(-1)) return true;
                if (event.getRepeatCount() > 0) return true;
                findViewById(R.id.btnSettings).requestFocus();
                return true;
            }
            if (key == KeyEvent.KEYCODE_DPAD_DOWN) {
                if (((SummaryScrollView) findViewById(R.id.summaryScroll)).moveReadingPosition(1)) return true;
                focusTile(Math.min(lastFocused, COLUMNS - 1));
                return true;
            }
            if (key == KeyEvent.KEYCODE_DPAD_LEFT || key == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (event.getRepeatCount() == 0) {
                    trailerController.clearFocus();
                    artworkSlideshow.move(key == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1);
                }
                return true;
            }
            return false;
        });
        artworkTarget.setOnClickListener(v -> {
            // Nothing to open: the artwork is only a backdrop for the description.
        });
        TextView btnWifi = findViewById(R.id.btnWifi);
        statusBar = new StatusBarController(this, btnWifi, findViewById(R.id.audioIndicator), handler,
                () -> {
                    boolean online = statusBar.hasInternet();
                    if (artworkSlideshow != null) artworkSlideshow.setOnline(online);
                    if (online) onStartupNetworkReady();
                },
                () -> trailerController.hasActiveSurface());

        grid = findViewById(R.id.grid);
        grid.setLayoutManager(new TvGridLayoutManager(this, COLUMNS));
        grid.setHasFixedSize(true);
        grid.setItemAnimator(null);
        dockDecoration = new DockDecoration(COLUMNS, density, artworkView);
        inputsPanel = new InputsPanel(this, findViewById(R.id.btnSettings), dockDecoration.sharedGlass());
        View statusCapsule = findViewById(R.id.statusCapsule);
        if (statusCapsule != null) statusCapsule.setBackground(dockDecoration.materialFor(statusCapsule, 16f));
        View topButtons = findViewById(R.id.topButtons);
        if (topButtons != null) topButtons.setTranslationY(-2f * density);
        View clock = findViewById(R.id.clock);
        if (clock != null) clock.setTranslationX(4f * density);
        View controlButton = findViewById(R.id.btnSettings);
        if (controlButton != null) {
            // Preserve the existing right-side icon position; inset only its circular backdrop.
            controlButton.setTranslationX(5.5f * density);
            int inset = Math.round(CONTROL_BUTTON_INSET_DP * density);
            controlButtonMaterial = new InsetDrawable(
                    dockDecoration.controlButtonMaterial(controlButton, 14f), inset);
            GradientDrawable white = new GradientDrawable();
            white.setShape(GradientDrawable.OVAL);
            white.setColor(Color.WHITE);
            // The frosted surface insets its own area by 0.75px (FrostedControls), so the white
            // circle takes the same hairline: both end up exactly the same size.
            controlButtonWhite = new InsetDrawable(white, inset + 1, inset + 1, inset + 1, inset + 1);
            controlButton.setBackground(null);
            controlButton.setOnFocusChangeListener((v, focused) -> updateControlButtonAppearance());
        }
        grid.addItemDecoration(dockDecoration);
        grid.setLayoutAnimation(new LayoutAnimationController(
                AnimationUtils.loadAnimation(this, R.anim.tile_enter), 0.025f));
        adapter = new AppAdapter(this, this, COLUMNS);
        grid.setAdapter(adapter);
        dockScroll = new DockScrollController(root, grid, COLUMNS, density, () -> homeResumed);
        trailerController = new TrailerController(new TrailerClient(this), handler, artworkTarget,
                topButtons, grid, artworkView, artworkSlideshow);
        detailsController = new ArtworkDetailsController(this, root, artworkView, artworkTarget,
                artworkDetails, trailerController,
                () -> { if (homeResumed && !artworkView.controlsVisible())
                    focusTile(Math.min(lastFocused, COLUMNS - 1)); },
                this::restorePendingArtworkFocus);

        // tvOS layout: push the dock row to the bottom of the screen; the grid hides below until you press Down.
        grid.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int h = b - t;
            int dockRow = getResources().getDimensionPixelSize(R.dimen.tile_row_height)
                    + (int) (18 * density);
            int want = Math.max(0, h - dockRow
                    - getResources().getDimensionPixelSize(R.dimen.dock_bottom_clearance));
            if (grid.getPaddingTop() != want) {
                grid.setPadding(grid.getPaddingLeft(), want, grid.getPaddingRight(), grid.getPaddingBottom());
            }
            float cell = (grid.getWidth() - grid.getPaddingLeft() - grid.getPaddingRight()) / (float) COLUMNS;
            float tile = getResources().getDimension(R.dimen.tile_width);
            findViewById(R.id.topButtons).setTranslationX(
                    getResources().getDimension(R.dimen.dock_inset) - (cell - tile) / 2f);
        });


        View btnInputs = findViewById(R.id.btnInputs);
        View btnSettings = controlButton;
        btnInputs.setOnClickListener(v -> toggleInputs());
        btnWifi.setOnClickListener(v -> open(new Intent(Settings.ACTION_WIFI_SETTINGS)));
        btnSettings.setOnClickListener(v -> toggleControlPanel());

        // Keep focus on the top bar at its ends and at the top: Android's focus finder would otherwise
        // jump to a tile far below when there is nothing in that direction.
        View.OnKeyListener pillKeys = (v, keyCode, event) -> {
            if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (v.getId() == R.id.btnSettings) {
                if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) return true;
                if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                    if (!focusArtwork()) focusTile(Math.min(lastFocused, COLUMNS - 1));
                    return true;
                }
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP) return true;
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT && v.getId() == R.id.btnInputs) return true;
            return keyCode == KeyEvent.KEYCODE_DPAD_RIGHT && v.getId() == R.id.btnSettings;
        };
        btnInputs.setOnKeyListener(pillKeys);
        btnWifi.setOnKeyListener(pillKeys);
        btnSettings.setOnKeyListener(pillKeys);


        statusBar.start();
        IntentFilter packages = new IntentFilter();
        packages.addAction(Intent.ACTION_PACKAGE_ADDED);
        packages.addAction(Intent.ACTION_PACKAGE_REMOVED);
        packages.addAction(Intent.ACTION_PACKAGE_REPLACED);
        packages.addAction(Intent.ACTION_PACKAGE_CHANGED);
        packages.addDataScheme("package");
        // Required when targeting Android 14: our own broadcast, so it must not be exported.
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(packagesChanged, packages, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(packagesChanged, packages);
        }
        // Detect standby on this firmware: HOME can stay resumed through it, so the screen
        // broadcast is the only reliable "exit from standby" signal.
        IntentFilter screen = new IntentFilter();
        screen.addAction(Intent.ACTION_SCREEN_OFF);
        screen.addAction(Intent.ACTION_SCREEN_ON);
        registerReceiver(screenReceiver, screen);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // The firmware can drop the accessibility service on reinstall/force-stop/reboot:
        // re-assert it (and verify via AccessibilityManager) every time Home comes back.
        A11yRebinder.ensureBound(this);
        if (!coldStartRebindScheduled) {
            coldStartRebindScheduled = true;
            // Volume key repeats only recover after a genuine rebind (see A11yRebinder).
            // BOOT_COMPLETED is not reliably delivered on this firmware, while the launcher
            // always resumes at boot: schedule the cycle from the first resume instead.
            handler.postDelayed(() -> A11yRebinder.forceRebind(this), 5000L);
        }
        ScreensaverBacklight.restore(this);
        detailsController.update();
        artworkView.setBackdropBlurred(false);
        homeResumed = true;
        startupCover.animate().cancel();
        startupCover.setAlpha(1f);
        startupCover.setVisibility(View.VISIBLE);
        foreground = new java.lang.ref.WeakReference<>(this);
        dockScroll.onHomeResume();
        // Start networking while package illustrations are being loaded, without delaying first draw.
        boolean online = statusBar.hasInternet();
        startupNetworkSeen |= online;
        artworkSlideshow.resume(online);
        handler.removeCallbacks(startupCoverFallback);
        // At boot Home resumes before the network is up. The short offline fallback would
        // uncover a black screen seconds before the first artwork could even load, so until
        // connectivity has been seen once, allow the full online load window instead.
        long fallbackMs = StartupPolicy.fallbackDelayMs(online || !startupNetworkSeen);
        android.util.Log.d("TvHomeStartup", "resume online=" + online
                + " networkSeen=" + startupNetworkSeen + " fallbackMs=" + fallbackMs);
        handler.postDelayed(startupCoverFallback, fallbackMs);
        // Loading screen (logo + bar) on the black cover: cold start and exit from standby only.
        boolean loading = !firstResumeDone || screenOffPending;
        firstResumeDone = true;
        screenOffPending = false;
        startStartupLoading(loading, fallbackMs);
        statusBar.resumeAudio();
        // The system may have trimmed the dock blur while Home was hidden; recapture once visible.
        handler.postDelayed(() -> { if (dockDecoration != null) dockDecoration.refreshIfNeeded(); }, 500);
        handler.postDelayed(() -> { if (dockDecoration != null) dockDecoration.refreshIfNeeded(); }, 2000);
        // Read these before the reload applies: rebinding can move focus to the first tile and overwrite them.
        final String returnKey = lastFocusedKey;
        final int returnSlot = lastFocused;
        statusBar.resumeWifi();

        // The package query runs off the UI thread; refocus once the list is applied. Always
        // refocus: after the reload the view that holds focus may no longer show the app it had.
        adapter.reloadAsync(changed -> {
            if (!homeResumed) return;
            if (changed) grid.scheduleLayoutAnimation();
            grid.post(() -> {
                int pos = adapter.positionOf(returnKey);
                focusTile(pos >= 0 ? pos : returnSlot);
                if (getIntent().getBooleanExtra(EXTRA_OPEN_INPUTS, false)) {
                    getIntent().removeExtra(EXTRA_OPEN_INPUTS);
                    showInputs();
                }
            });
        });
    }

    /** Shows or hides the loading bar on the cover. The bar climbs towards 90% over the
     *  fallback window; revealStartupContent() finishes it at 100% before uncovering. */
    private void startStartupLoading(boolean loading, long durationMs) {
        startupProgress.setVisibility(loading ? View.VISIBLE : View.INVISIBLE);
        if (startupProgressAnimator != null) startupProgressAnimator.cancel();
        if (!loading) return;
        startupProgress.setProgress(0);
        startupProgressAnimator = ObjectAnimator.ofInt(startupProgress, "progress", 0, 90);
        startupProgressAnimator.setDuration(durationMs);
        startupProgressAnimator.setInterpolator(new android.view.animation.LinearInterpolator());
        startupProgressAnimator.start();
    }

    /** First connectivity of a cold start: give the artwork a full load window before the
     *  bounded fallback is allowed to uncover the dock without it. */
    private void onStartupNetworkReady() {
        if (startupNetworkSeen) return;
        startupNetworkSeen = true;
        if (!homeResumed || startupCover == null || startupCover.getVisibility() != View.VISIBLE) return;
        if (artworkView.currentItem() != null) return;
        android.util.Log.d("TvHomeStartup", "network ready without frame: extending fallback");
        handler.removeCallbacks(startupCoverFallback);
        handler.postDelayed(startupCoverFallback, StartupPolicy.fallbackDelayMs(true));
    }

    private void revealStartupContent() {
        revealStartupContent(false);
    }

    private void revealStartupFallback() {
        revealStartupContent(true);
    }

    private void revealStartupContent(boolean fallback) {
        if (!homeResumed || startupCover == null) return;
        boolean hasFrame = artworkView.currentItem() != null;
        if (!StartupPolicy.canReveal(hasFrame, fallback) || (fallback && hasFrame)) return;
        if (startupCover.getVisibility() == View.VISIBLE) {
            android.util.Log.d("TvHomeStartup", "reveal fallback=" + fallback + " hasFrame=" + hasFrame);
            startupProgress.setProgress(100);
        }
        if (startupProgressAnimator != null) startupProgressAnimator.cancel();
        handler.removeCallbacks(startupCoverFallback);
        // Normal starts reveal the complete artwork and chrome together. Offline or after a
        // bounded network failure, the dock and controls remain usable without artwork.
        startupCover.animate().cancel();
        startupCover.animate().alpha(0f).setDuration(ArtworkBackdropView.SLIDE_TRANSITION_MS)
                .withEndAction(() -> {
                    if (startupCover != null) startupCover.setVisibility(View.GONE);
                }).start();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent.getBooleanExtra(EXTRA_OPEN_INPUTS, false)) {
            if (homeResumed) {
                intent.removeExtra(EXTRA_OPEN_INPUTS);
                runOnUiThread(this::toggleInputs);
            }
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        artworkView.setBackdropBlurred(false);
        homeResumed = false;
        if (foreground.get() == this) foreground.clear();
        dismissInputs();
        dockScroll.onHomePause();
        if (controlPanel != null) controlPanel.dismissForSwitch();
        artworkSlideshow.pause();
        handler.removeCallbacks(startupCoverFallback);
        if (startupProgressAnimator != null) startupProgressAnimator.cancel();
        adapter.cancelPendingReload();
        trailerController.pause();
        statusBar.pauseWifi();
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        // Free the shared blurred bitmaps while another app is in front; the next artwork
        // frame recaptures them, so nothing changes visually on return.
        if (level >= TRIM_MEMORY_UI_HIDDEN && dockDecoration != null) dockDecoration.releaseBackdrop();
    }

    @Override
    protected void onDestroy() {
        statusBar.close();
        super.onDestroy();
        adapter.shutdown();
        trailerController.close();
        artworkSlideshow.close();
        artworkView.close();
        unregisterReceiver(packagesChanged);
        unregisterReceiver(screenReceiver);
    }

    @Override
    public void onBackPressed() {
        if (editingPosition != RecyclerView.NO_POSITION) {
            exitEditing(true);   // Back cancels the move and restores the previous order
            return;
        }
        if (inputsPanel != null && inputsPanel.isShowing()) {
            dismissInputs();
            return;
        }
        if (artworkTarget.hasFocus() && trailerController.isActiveOrHidden()) {
            trailerController.finishVisible();
            return;
        }
        if (artworkTarget.hasFocus()) focusTile(Math.min(lastFocused, COLUMNS - 1));
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.KEYCODE_SETTINGS || event.getKeyCode() == KeyEvent.KEYCODE_MENU) {
            if (ShellKeyBridge.isActive()) return false;
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) toggleControlPanel();
            return true;
        }
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK
                && inputsPanel != null && inputsPanel.isShowing()) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) dismissInputs();
            return true;
        }
        // Other firmware versions deliver Source directly to the foreground activity.
        if (event.getKeyCode() == KeyEvent.KEYCODE_TV_INPUT) {
            if (ShellKeyBridge.isActive()) return false;
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                toggleInputs();
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    // ---- tile focus -----------------------------------------------------------------------------

    @Override
    public void onTileFocused(int position, View card) {
        artworkView.setBackdropBlurred(position >= COLUMNS);
        if (pendingArtworkFocus != RecyclerView.NO_POSITION && pendingArtworkFocus != position)
            pendingArtworkFocus = RecyclerView.NO_POSITION;
        lastFocused = position;
        lastFocusedKey = adapter.keyAt(position);
        dockScroll.onTileFocused(position, card);
    }

    // ---- navigation ------------------------------------------------------------------------------

    private boolean focusArtwork() {
        return ArtworkPolicy.hasDetail(artworkView.currentItem()) && artworkTarget.requestFocus();
    }

    private void restorePendingArtworkFocus() {
        if (pendingArtworkFocus == RecyclerView.NO_POSITION) return;
        int requestedFrom = pendingArtworkFocus;
        artworkTarget.post(() -> {
            if (pendingArtworkFocus != requestedFrom) return;
            View focused = getCurrentFocus();
            if (focused == null || focused.getId() != R.id.card || lastFocused != requestedFrom) {
                pendingArtworkFocus = RecyclerView.NO_POSITION;
                return;
            }
            pendingArtworkFocus = RecyclerView.NO_POSITION;
            focusArtwork();
        });
    }

    @Override
    public boolean onTileVerticalKey(int position, int keyCode) {
        if (editingPosition != RecyclerView.NO_POSITION) {
            moveEditingVertical(position, keyCode);
            return true;
        }
        int count = adapter.getItemCount();
        int target;
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            if (position < COLUMNS) {
                if (focusArtwork()) {
                    pendingArtworkFocus = RecyclerView.NO_POSITION;
                    return true;
                }
                // The first catalogue frame may still be loading just after Home resumes.
                // Hold this request here so Android cannot jump to the clock/settings capsule.
                pendingArtworkFocus = position;
                return true;
            }
            target = position - COLUMNS;
        } else {
            int lastRowStart = ((count - 1) / COLUMNS) * COLUMNS;
            if (position >= lastRowStart) return true;     // already on the last row: stay put
            target = Math.min(position + COLUMNS, count - 1);
        }
        dockScroll.expectVertical(target, keyCode == KeyEvent.KEYCODE_DPAD_UP ? -1 : 1);
        focusTile(target);
        return true;
    }

    @Override
    public boolean onTileHorizontalKey(int position, int keyCode) {
        if (editingPosition != RecyclerView.NO_POSITION) {
            moveEditingHorizontal(position, keyCode);
            return true;
        }
        int count = adapter.getItemCount();
        int rowStart = (position / COLUMNS) * COLUMNS;
        int rowEnd = Math.min(rowStart + COLUMNS, count) - 1;
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
            if (position > rowStart) {
                focusTile(position - 1);
                return true;
            }
            // Preserve the dock's existing left-edge stop; later rows wrap to their previous row.
            if (rowStart >= COLUMNS) {
                int target = rowStart - 1;
                // This wrap also moves focus up one row, so reverse the grid by one row too.
                dockScroll.expectVertical(target, -1);
                focusTile(target);
            }
            return true;
        }
        if (position < rowEnd) {
            focusTile(position + 1);
            return true;
        }
        // Right at a row edge continues at the beginning of the next row instead of escaping
        // upward to the settings capsule or into another focusable view.
        if (rowEnd + 1 < count) focusTile(rowEnd + 1);
        return true;
    }

    // ---- move mode (long press on OK) -------------------------------------------

    @Override
    public boolean onTileLongClick(int position) {
        if (editingPosition != RecyclerView.NO_POSITION) return true; // already moving
        editingPosition = position;
        editingBackup = adapter.snapshotOrder();
        adapter.setEditingPosition(position);
        Toast.makeText(this, R.string.move_app_instructions,
                Toast.LENGTH_LONG).show();
        return true;
    }

    @Override
    public boolean isEditing() {
        return editingPosition != RecyclerView.NO_POSITION;
    }

    @Override
    public void onTileValidate() {
        exitEditing(false);
    }

    /** Swap the moved tile with the neighbour in the given direction, like normal navigation. */
    private void moveEditingVertical(int position, int keyCode) {
        int count = adapter.getItemCount();
        int target = -1;
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            if (position < COLUMNS) return;            // stay in the dock, never jump to the artwork
            target = position - COLUMNS;
        } else {
            int lastRowStart = ((count - 1) / COLUMNS) * COLUMNS;
            if (position >= lastRowStart) return;      // already on the last row
            target = Math.min(position + COLUMNS, count - 1);
        }
        moveEditingTo(target);
    }

    private void moveEditingHorizontal(int position, int keyCode) {
        int count = adapter.getItemCount();
        int rowStart = (position / COLUMNS) * COLUMNS;
        int rowEnd = Math.min(rowStart + COLUMNS, count) - 1;
        int target = -1;
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
            if (position > rowStart) target = position - 1;
            else if (rowStart >= COLUMNS) target = rowStart - 1;   // wrap to the previous row's end
        } else {
            if (position < rowEnd) target = position + 1;
            else if (rowEnd + 1 < count) target = rowEnd + 1;       // wrap to the next row's start
        }
        moveEditingTo(target);
    }

    private void moveEditingTo(int target) {
        if (target < 0 || target == editingPosition) return;
        adapter.moveItem(editingPosition, target);
        editingPosition = target;
        adapter.setEditingPosition(target);
        focusTile(target);
    }

    private void exitEditing(boolean cancel) {
        int pos = editingPosition;
        editingPosition = RecyclerView.NO_POSITION;
        adapter.setEditingPosition(RecyclerView.NO_POSITION);
        if (cancel && editingBackup != null) adapter.restoreOrder(editingBackup);
        editingBackup = null;
        if (pos != RecyclerView.NO_POSITION && adapter.getItemCount() > 0)
            focusTile(Math.min(pos, adapter.getItemCount() - 1));
    }

    private void focusTile(int position) {
        if (adapter.getItemCount() == 0) return;
        final int pos = Math.max(0, Math.min(position, adapter.getItemCount() - 1));
        RecyclerView.ViewHolder vh = grid.findViewHolderForAdapterPosition(pos);
        if (vh != null) {
            View card = vh.itemView.findViewById(R.id.card);
            // Restore the shelf even when the same card kept focus while another app was open.
            if (card.isFocused()) onTileFocused(pos, card);
            else card.requestFocus();
            return;
        }
        // Not laid out yet: scroll there, then focus once the scroll settles.
        grid.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(@NonNull RecyclerView rv, int newState) {
                if (newState != RecyclerView.SCROLL_STATE_IDLE) return;
                rv.removeOnScrollListener(this);
                RecyclerView.ViewHolder h = rv.findViewHolderForAdapterPosition(pos);
                View target = h != null ? h.itemView.findViewById(R.id.card) : rv.getChildAt(0);
                if (target != null) target.requestFocus();
            }
        });
        grid.smoothScrollToPosition(pos);
    }

    // ---- top bar ---------------------------------------------------------------------------------

    private void open(Intent i) {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(i);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, R.string.not_available, Toast.LENGTH_SHORT).show();
        } catch (SecurityException e) {
            Toast.makeText(this, R.string.not_available, Toast.LENGTH_SHORT).show();
        }
    }

    /** TV remotes should move focus silently; sound effects stay enabled on other form factors. */
    private static void disableSoundEffects(View view) {
        view.setSoundEffectsEnabled(false);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) disableSoundEffects(group.getChildAt(i));
        }
    }

    private void toggleControlPanel() {
        if (controlPanel != null && controlPanel.isShowing()) {
            controlPanel.dismiss();
            return;
        }
        if (inputsPanel != null) inputsPanel.dismissForSwitch();
        if (controlPanel != null) controlPanel.dismissForSwitch();
        {
            Runnable[] actions = new Runnable[12];
            actions[ControlPanel.POWER] = this::showPowerOptions;
            actions[ControlPanel.SETTINGS] = () -> open(DeviceSettingsActivity.intent(this, "device"));
            actions[ControlPanel.WIFI] = () -> open(DeviceSettingsActivity.intent(this, "wifi"));
            actions[ControlPanel.AUDIO] = () -> open(new Intent(Settings.ACTION_SOUND_SETTINGS));
            actions[ControlPanel.TIMER] = () -> openTvSettings(".partnercustomizer.timer.TimerActivity");
            actions[ControlPanel.DEVICES] = () -> openTvSettings(".accessories.AddAccessoryActivity");
            actions[ControlPanel.CAPTIONS] = () -> open(DeviceSettingsActivity.intent(this, "captions"));
            actions[ControlPanel.SOURCES] = this::showInputs;
            actions[ControlPanel.APPS] = () -> focusTile(Math.min(COLUMNS, adapter.getItemCount() - 1));
            // Long-press on the Applications tile: system details of the currently focused app.
            actions[ControlPanel.APP_INFO] = () -> {
                String pkg = adapter.pkgAt(lastFocused);
                if (pkg != null) AppAdapter.openDetails(this, pkg);
            };
            String network = statusBar.networkName();
            if (network.equals(getString(R.string.wifi))) network = statusBar.hasInternet() ? getString(R.string.connected) : "";
            controlPanel = new ControlPanel(this, findViewById(R.id.btnSettings), actions, network,
                    dockDecoration.sharedGlass());
            controlPanel.setOnClosed(() -> {
                controlPanelOpen = false;
                updateControlButtonAppearance();
            });
            controlPanel.setOnFocusChanged(this::updateControlButtonAppearance);
        }
        controlPanelOpen = true;
        updateControlButtonAppearance();
        controlPanel.show(root);
    }

    private void updateControlButtonAppearance() {
        View button = findViewById(R.id.btnSettings);
        ImageView icon = findViewById(R.id.btnSettingsIcon);
        if (button == null) return;
        boolean focused = button.hasFocus();
        boolean panelOpen = controlPanelOpen && controlPanel != null && controlPanel.isShowing();
        if (panelOpen) {
            // While the popup owns the window focus, button.hasFocus() is unreliable (it can
            // stay true after a click): only trust the real current focus. White + dark icon
            // when the focus is on the button or its anchor proxy, black + white icon otherwise.
            boolean anchorFocused = controlPanel.isAnchorFocused();
            if (anchorFocused) {
                button.setBackground(controlButtonWhite);
                if (icon != null) icon.setColorFilter(0xFF0B0C08);
            } else {
                button.setBackground(controlButtonMaterial);
                if (icon != null) icon.setColorFilter(Color.WHITE);
            }
        } else {
            button.setBackground(focused ? controlButtonMaterial : null);
            if (icon != null) icon.setColorFilter(Color.WHITE);
        }
    }

    private void openTvSettings(String activity) {
        open(new Intent().setClassName("com.android.tv.settings", "com.android.tv.settings" + activity));
    }

    private void showPowerOptions() {
        if (!SourceKeyService.showPowerOptions()) {
            new android.app.AlertDialog.Builder(this).setTitle(R.string.power)
                    .setMessage(R.string.power_unavailable)
                    .setPositiveButton(R.string.close, null).show();
        }
    }

    /** Dropdown menu under the Inputs pill: HDMI ports (with connection state), AV and Live TV. */
    private void toggleInputs() {
        if (inputsPanel == null) return;
        if (controlPanel != null) controlPanel.dismissForSwitch();
        inputsPanel.toggle();
    }

    private void dismissInputs() {
        if (inputsPanel != null) inputsPanel.dismiss();
    }

    private void showInputs() {
        if (inputsPanel == null) return;
        if (controlPanel != null) controlPanel.dismissForSwitch();
        inputsPanel.show();
    }
}
