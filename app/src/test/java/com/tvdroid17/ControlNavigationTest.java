package com.tvdroid17;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ControlNavigationTest {
    @Test public void noRemotePathTargetsTheRemovedHomeButton() {
        for (int button = 0; button <= 10; button++) {
            for (int direction = 0; direction <= 3; direction++) {
                int target = ControlNavigation.next(button, direction);
                assertTrue(target >= 0 && target <= 10);
                assertTrue(target != 9);
            }
        }
    }

    @Test public void principalRemotePathsAreLocked() {
        assertEquals(3, ControlNavigation.next(0, ControlNavigation.DOWN));
        assertEquals(10, ControlNavigation.next(2, ControlNavigation.UP));
        assertEquals(0, ControlNavigation.next(3, ControlNavigation.UP));
        assertEquals(8, ControlNavigation.next(7, ControlNavigation.RIGHT));
        assertEquals(2, ControlNavigation.next(10, ControlNavigation.LEFT));
    }
}
