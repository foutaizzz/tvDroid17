package com.tvdroid17;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class LogoBoundsTest {
    @Test public void fullyTransparentLogoHasNoBounds() {
        assertNull(LogoBounds.find(new int[12], 4, 3));
    }

    @Test public void boundsIncludeEveryPixelWithNonZeroAlpha() {
        int[] pixels = new int[20];
        pixels[2] = 0x01000000;
        pixels[7] = 0xFF000000;
        pixels[13] = 0x80FFFFFF;
        pixels[18] = 0xFFFFFFFF;
        assertArrayEquals(new int[]{1, 0, 3, 5}, LogoBounds.find(pixels, 4, 5));
    }
}
