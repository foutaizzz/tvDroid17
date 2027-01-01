package com.tvdroid17;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.AudioPlaybackConfiguration;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;
import androidx.annotation.NonNull;
import java.util.List;
import java.util.function.BooleanSupplier;

/** Network, clock-minute and background-audio state shown in the Home status capsule. */
final class StatusBarController {
    private static final long MINUTE_MS = 60_000L;
    private final Activity activity;
    private final TextView wifiButton;
    private final View audioIndicator;
    private final Handler handler;
    private final Runnable artworkConnectivity;
    private final BooleanSupplier trailerActive;
    private AudioManager audioManager;
    private boolean audioCallbackRegistered;
    private boolean networkCallbackRegistered;
    private boolean wifiPermissionToastShown;

    private final ConnectivityManager.NetworkCallback networkCallback = new ConnectivityManager.NetworkCallback() {
        @Override public void onAvailable(@NonNull Network network) {
            handler.post(StatusBarController.this::updateWifiLabel);
            handler.post(artworkConnectivity);
        }

        @Override public void onLost(@NonNull Network network) {
            handler.post(StatusBarController.this::updateWifiLabel);
            handler.post(artworkConnectivity);
        }

        @Override public void onCapabilitiesChanged(@NonNull Network network,
                @NonNull NetworkCapabilities capabilities) {
            handler.post(artworkConnectivity);
        }
    };
    private final Runnable minuteTick = new Runnable() {
        @Override public void run() {
            updateWifiLabel();
            handler.postDelayed(this, MINUTE_MS);
        }
    };
    private final AudioManager.AudioPlaybackCallback audioCallback = new AudioManager.AudioPlaybackCallback() {
        @Override public void onPlaybackConfigChanged(List<AudioPlaybackConfiguration> configurations) {
            handler.post(() -> updateAudioIndicator(configurations));
        }
    };

    StatusBarController(Activity activity, TextView wifiButton, View audioIndicator, Handler handler,
            Runnable artworkConnectivity, BooleanSupplier trailerActive) {
        this.activity = activity;
        this.wifiButton = wifiButton;
        this.audioIndicator = audioIndicator;
        this.handler = handler;
        this.artworkConnectivity = artworkConnectivity;
        this.trailerActive = trailerActive;
    }

    void start() {
        ConnectivityManager manager = activity.getSystemService(ConnectivityManager.class);
        if (manager != null) {
            manager.registerDefaultNetworkCallback(networkCallback);
            networkCallbackRegistered = true;
        }
    }

    boolean hasInternet() {
        ConnectivityManager manager = activity.getSystemService(ConnectivityManager.class);
        Network network = manager == null ? null : manager.getActiveNetwork();
        NetworkCapabilities capabilities = network == null ? null : manager.getNetworkCapabilities(network);
        return capabilities != null
                && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
    }

    String networkName() {
        CharSequence value = wifiButton.getTooltipText();
        return value == null ? "" : value.toString();
    }

    /** Audio remains observed while Home is paused, because overlays still show the status capsule. */
    void resumeAudio() {
        if (audioManager == null) audioManager = activity.getSystemService(AudioManager.class);
        if (audioManager == null) return;
        if (!audioCallbackRegistered) {
            audioManager.registerAudioPlaybackCallback(audioCallback, handler);
            audioCallbackRegistered = true;
        }
        updateAudioIndicator(audioManager.getActivePlaybackConfigurations());
    }

    void resumeWifi() {
        updateWifiLabel();
        handler.removeCallbacks(minuteTick);
        handler.postDelayed(minuteTick, MINUTE_MS);
    }

    void pauseWifi() {
        handler.removeCallbacks(minuteTick);
    }

    void close() {
        pauseWifi();
        if (audioCallbackRegistered && audioManager != null) {
            audioManager.unregisterAudioPlaybackCallback(audioCallback);
            audioCallbackRegistered = false;
        }
        if (networkCallbackRegistered) {
            ConnectivityManager manager = activity.getSystemService(ConnectivityManager.class);
            if (manager != null) manager.unregisterNetworkCallback(networkCallback);
            networkCallbackRegistered = false;
        }
    }

    private void updateAudioIndicator(List<AudioPlaybackConfiguration> configurations) {
        if (audioIndicator == null) return;
        boolean playing = false;
        if (configurations != null) {
            for (AudioPlaybackConfiguration configuration : configurations) {
                if (configuration == null) continue;
                AudioAttributes attributes = configuration.getAudioAttributes();
                int usage = attributes == null ? AudioAttributes.USAGE_UNKNOWN : attributes.getUsage();
                if (usage == AudioAttributes.USAGE_MEDIA || usage == AudioAttributes.USAGE_GAME
                        || usage == AudioAttributes.USAGE_UNKNOWN) {
                    playing = true;
                    break;
                }
            }
        }
        if (trailerActive.getAsBoolean()) playing = false;
        audioIndicator.setVisibility(playing ? View.VISIBLE : View.GONE);
    }

    /** Runtime permission required to read the SSID on this Android version, or null before API 29. */
    static String ssidPermission(int sdkInt) {
        if (sdkInt < 29) return null;
        return sdkInt >= 33 ? Manifest.permission.NEARBY_WIFI_DEVICES
                : Manifest.permission.ACCESS_FINE_LOCATION;
    }

    /** Shows the Wi-Fi network name when available, otherwise the connection type. */
    private void updateWifiLabel() {
        String text = activity.getString(R.string.wifi);
        String permission = ssidPermission(Build.VERSION.SDK_INT);
        boolean canReadSsid = permission == null
                || activity.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
        try {
            ConnectivityManager manager = (ConnectivityManager) activity.getSystemService(Context.CONNECTIVITY_SERVICE);
            Network network = manager != null ? manager.getActiveNetwork() : null;
            NetworkCapabilities capabilities = network != null ? manager.getNetworkCapabilities(network) : null;
            if (capabilities == null) {
                text = activity.getString(R.string.offline);
            } else if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
                text = activity.getString(R.string.ethernet);
            } else if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                WifiManager wifi = (WifiManager) activity.getApplicationContext()
                        .getSystemService(Context.WIFI_SERVICE);
                WifiInfo info = canReadSsid && wifi != null ? wifi.getConnectionInfo() : null;
                String ssid = info != null ? info.getSSID() : null;
                if (ssid != null) {
                    ssid = ssid.replace("\"", "").trim();
                    if (!ssid.isEmpty() && !ssid.contains("unknown") && !ssid.equals("0x")) text = ssid;
                } else if (!canReadSsid && !wifiPermissionToastShown) {
                    wifiPermissionToastShown = true;
                    Toast.makeText(activity, R.string.wifi_permission_needed, Toast.LENGTH_LONG).show();
                }
            }
        } catch (Exception ignored) {
        }
        wifiButton.setContentDescription(activity.getString(R.string.wifi) + ": " + text);
        wifiButton.setTooltipText(text);
    }
}
