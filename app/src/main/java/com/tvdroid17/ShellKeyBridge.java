package com.tvdroid17;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

/** ADB-shell entry point protected by INJECT_EVENTS; keeps the overlay activity private. */
public final class ShellKeyBridge extends BroadcastReceiver {
    static final String ACTION_ACTIVATE = "com.tvdroid17.action.ACTIVATE_SHELL_KEYS";
    static final String ACTION_HEARTBEAT = "com.tvdroid17.action.SHELL_KEYS_HEARTBEAT";
    static final String ACTION_DEACTIVATE = "com.tvdroid17.action.DEACTIVATE_SHELL_KEYS";
    static final String ACTION_OPEN_CONTROLS = "com.tvdroid17.action.OPEN_CONTROLS";
    static final String ACTION_OPEN_INPUTS = "com.tvdroid17.action.OPEN_INPUTS";
    private static final long LEASE_TIMEOUT_MS = 6_000L;
    private static final Handler HANDLER = new Handler(Looper.getMainLooper());
    private static boolean active;
    private static final Runnable EXPIRE = () -> {
        active = false;
        SourceKeyService.refreshKeyFilter();
    };

    static boolean isActive() {
        return active;
    }

    private static void renewLease() {
        boolean changed = !active;
        active = true;
        HANDLER.removeCallbacks(EXPIRE);
        HANDLER.postDelayed(EXPIRE, LEASE_TIMEOUT_MS);
        if (changed) SourceKeyService.refreshKeyFilter();
    }

    private static void deactivate() {
        active = false;
        HANDLER.removeCallbacks(EXPIRE);
        SourceKeyService.refreshKeyFilter();
    }

    @Override public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (ACTION_ACTIVATE.equals(action) || ACTION_HEARTBEAT.equals(action)) {
            renewLease();
            return;
        }
        if (ACTION_DEACTIVATE.equals(action)) {
            deactivate();
            return;
        }
        if (!ACTION_OPEN_CONTROLS.equals(action) && !ACTION_OPEN_INPUTS.equals(action)) return;
        if (!active) renewLease();
        boolean inputs = ACTION_OPEN_INPUTS.equals(action);
        if (!RemoteControlsActivity.switchTo(inputs)) {
            if (inputs ? MainActivity.toggleForegroundInputs() : MainActivity.toggleForegroundControls()) return;
            context.startActivity(new Intent(context, RemoteControlsActivity.class)
                    .putExtra(MainActivity.EXTRA_OPEN_INPUTS, inputs)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        }
    }
}
