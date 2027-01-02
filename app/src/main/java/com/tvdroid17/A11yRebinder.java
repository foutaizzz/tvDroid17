package com.tvdroid17;

import android.Manifest;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.accessibility.AccessibilityManager;

/**
 * Keeps SourceKeyService bound. Some firmwares (Xiaomi) drop third-party accessibility
 * services on package reinstall, force-stop or reboot, which kills the SET/INPUT keys.
 * This receiver re-asserts the binding on boot and after our own package is replaced,
 * and MainActivity re-checks on every resume. Verification uses AccessibilityManager,
 * not just the settings string.
 */
public class A11yRebinder extends BroadcastReceiver {
    private static final int MAX_TRIES = 6;
    private static final long RETRY_DELAY_MS = 1500L;
    private static final long BOOT_SETTLE_MS = 5000L;
    /** An in-flight marker older than this is stale (the delayed callback vanished with a
     *  stopped host) and no longer blocks a rebind. */
    private static final long REBIND_TIMEOUT_MS = 30_000L;
    private static long rebindStartedAt;

    private static boolean rebindInFlight() {
        return rebindStartedAt != 0
                && android.os.SystemClock.elapsedRealtime() - rebindStartedAt <= REBIND_TIMEOUT_MS;
    }

    private static void beginRebind() {
        rebindStartedAt = android.os.SystemClock.elapsedRealtime();
    }

    private static void endRebind() {
        rebindStartedAt = 0;
    }

    @Override public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)) {
            // The binding made early during boot leaves volume long-press repeats broken on
            // the Xiaomi firmware; only a real rebind (what a reinstall does) restores them.
            // Wait for the system to settle, then cycle the service once.
            new Handler(Looper.getMainLooper()).postDelayed(
                    () -> forceRebind(context.getApplicationContext()), BOOT_SETTLE_MS);
        } else if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            ensureBound(context.getApplicationContext(), 0);
        }
    }

    /** Reproduces the reinstall-time rebind: disable then re-enable our service so the
     *  firmware rebuilds its key filtering, which restores volume key repeats. If the
     *  service is not enabled at all, a plain re-assert is enough. */
    static void forceRebind(Context context) {
        if (rebindInFlight()) return;
        if (context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS)
                != PackageManager.PERMISSION_GRANTED) return;
        beginRebind();
        android.util.Log.d("TvHomeKeys", "forceRebind");
        String id = new ComponentName(context, SourceKeyService.class).flattenToString();
        ContentResolver cr = context.getContentResolver();
        String enabled;
        try {
            enabled = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (!hasService(enabled, id)) {
                endRebind();
                ensureBound(context);
                return;
            }
            Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                    withoutService(enabled, id));
        } catch (SecurityException unavailable) {
            endRebind();
            return;
        }
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            try {
                String current = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
                Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                        withService(current, id));
                Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1);
            } catch (SecurityException unavailable) {
                // ensureBound below re-asserts what it can.
            }
            endRebind();
            android.util.Log.d("TvHomeKeys", "forceRebind done");
            ensureBound(context);
        }, RETRY_DELAY_MS);
    }

    /** Re-assert the service if AccessibilityManager does not list it; retries a few times. */
    static void ensureBound(Context context) {
        ensureBound(context, 0);
    }

    private static void ensureBound(Context context, int attempt) {
        if (isBound(context)) return;
        if (context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS)
                != PackageManager.PERMISSION_GRANTED) return;
        String id = new ComponentName(context, SourceKeyService.class).flattenToString();
        ContentResolver cr = context.getContentResolver();
        try {
            String enabled = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, withService(enabled, id));
            Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1);
        } catch (SecurityException unavailable) {
            return;
        }
        if (attempt + 1 < MAX_TRIES) {
            new Handler(Looper.getMainLooper()).postDelayed(
                    () -> ensureBound(context, attempt + 1), RETRY_DELAY_MS);
        }
    }

    /** Adds our service without disabling any accessibility service already enabled by the user. */
    static String withService(String enabled, String id) {
        String others = withoutService(enabled, id);
        return others.isEmpty() ? id : others + ":" + id;
    }

    /** Removes every form of our service, keeping the other enabled services untouched. */
    static String withoutService(String enabled, String id) {
        String shortId = shortForm(id);
        StringBuilder result = new StringBuilder();
        if (enabled != null) {
            for (String value : enabled.split(":")) {
                String service = value.trim();
                if (service.isEmpty() || service.equals(id) || service.equals(shortId)) continue;
                if (result.length() > 0) result.append(':');
                result.append(service);
            }
        }
        return result.toString();
    }

    private static boolean hasService(String enabled, String id) {
        if (enabled == null) return false;
        String shortId = shortForm(id);
        for (String value : enabled.split(":")) {
            String service = value.trim();
            if (service.equals(id) || service.equals(shortId)) return true;
        }
        return false;
    }

    static String shortForm(String id) {
        int separator = id.indexOf('/');
        if (separator < 0) return id;
        String pkg = id.substring(0, separator);
        String className = id.substring(separator + 1);
        return className.startsWith(pkg + ".")
                ? pkg + "/." + className.substring(pkg.length() + 1) : id;
    }

    private static boolean isBound(Context context) {
        AccessibilityManager am = (AccessibilityManager) context.getSystemService(Context.ACCESSIBILITY_SERVICE);
        if (am == null) return false;
        String id = new ComponentName(context, SourceKeyService.class).flattenToString();
        for (AccessibilityServiceInfo info : am.getEnabledAccessibilityServiceList(
                AccessibilityServiceInfo.FEEDBACK_ALL_MASK)) {
            if (id.equals(info.getId())) return true;
        }
        return false;
    }
}
