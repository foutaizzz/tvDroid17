package com.tvdroid17;

import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

/** Filters Source and SET keys globally; can open native power options on an explicit control-centre click.
 * No window content, text, account data, network access or direct shutdown command. */
public class SourceKeyService extends AccessibilityService {
    private static SourceKeyService connected;
    private boolean screenOnRegistered;
    private final BroadcastReceiver screenOnReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            // Waking from standby breaks volume key repeats exactly like booting does:
            // give the system a moment, then cycle the binding once.
            new Handler(Looper.getMainLooper()).postDelayed(
                    () -> A11yRebinder.forceRebind(SourceKeyService.this), 1500L);
        }
    };

    @Override protected void onServiceConnected() {
        android.util.Log.d("TvHomeKeys", "service connected");
        connected = this;
        if (!screenOnRegistered) {
            registerReceiver(screenOnReceiver, new IntentFilter(Intent.ACTION_SCREEN_ON));
            screenOnRegistered = true;
        }
        refreshKeyFilter();
    }

    static void refreshKeyFilter() {
        SourceKeyService service = connected;
        if (service == null) return;
        AccessibilityServiceInfo info = service.getServiceInfo();
        if (info == null) return;
        if (ShellKeyBridge.isActive()) {
            info.flags &= ~AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS;
        } else {
            info.flags |= AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS;
        }
        service.setServiceInfo(info);
    }

    @Override public void onDestroy() {
        if (screenOnRegistered) {
            unregisterReceiver(screenOnReceiver);
            screenOnRegistered = false;
        }
        if (connected == this) connected = null;
        super.onDestroy();
    }

    /** Opens the native confirmation/options only; never sends a sleep or shutdown command. */
    static boolean showPowerOptions() {
        return connected != null && connected.performGlobalAction(GLOBAL_ACTION_POWER_DIALOG);
    }
    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        if (ShellKeyBridge.isActive()) return false;
        if (event.getKeyCode() == KeyEvent.KEYCODE_VOLUME_UP
                || event.getKeyCode() == KeyEvent.KEYCODE_VOLUME_DOWN) {
            android.util.Log.d("TvHomeKeys", "volume action=" + event.getAction()
                    + " repeat=" + event.getRepeatCount()
                    + " deviceId=" + event.getDeviceId()
                    + " eventTime=" + event.getEventTime());
        }
        if (event.getKeyCode() == KeyEvent.KEYCODE_SETTINGS) {
            if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
                // Overlay already open: cross-toggle or close. Else home panel, else overlay.
                if (!RemoteControlsActivity.switchTo(false) && !MainActivity.toggleForegroundControls())
                    startActivity(new Intent(this, RemoteControlsActivity.class)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
            }
            return true;
        }
        if (event.getKeyCode() != KeyEvent.KEYCODE_TV_INPUT) return false;
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
            // INPUT behaves like SET: overlay on top of the current app, never back to home.
            if (!RemoteControlsActivity.switchTo(true) && !MainActivity.toggleForegroundInputs()) {
                startActivity(new Intent(this, RemoteControlsActivity.class)
                        .putExtra(MainActivity.EXTRA_OPEN_INPUTS, true)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
            }
        }
        return true;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // No accessibility event data is inspected or retained.
    }

    @Override
    public void onInterrupt() {
    }
}
