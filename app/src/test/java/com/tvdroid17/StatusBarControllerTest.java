package com.tvdroid17;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import android.Manifest;
import org.junit.Test;

public class StatusBarControllerTest {
    @Test public void ssidPermissionFollowsAndroidVersions() {
        assertNull(StatusBarController.ssidPermission(26));
        assertNull(StatusBarController.ssidPermission(28));
        assertEquals(Manifest.permission.ACCESS_FINE_LOCATION, StatusBarController.ssidPermission(29));
        assertEquals(Manifest.permission.ACCESS_FINE_LOCATION, StatusBarController.ssidPermission(32));
        assertEquals(Manifest.permission.NEARBY_WIFI_DEVICES, StatusBarController.ssidPermission(33));
        assertEquals(Manifest.permission.NEARBY_WIFI_DEVICES, StatusBarController.ssidPermission(34));
    }
}
