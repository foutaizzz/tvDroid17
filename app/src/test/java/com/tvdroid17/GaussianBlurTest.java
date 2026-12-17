package com.tvdroid17;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import org.junit.Test;

public class GaussianBlurTest {
    @Test public void constantImageIsUnchangedAtAnyRadius() {
        for (float radius : new float[]{3f, 25f}) {
            int[] pixels = new int[16 * 9];
            Arrays.fill(pixels, 0xFF3366AA);
            int[] expected = pixels.clone();
            GaussianBlur.blur(pixels, 16, 9, radius);
            assertArrayEquals(expected, pixels);
        }
    }

    @Test public void weightsAreNormalized() {
        for (float[] weights : new float[][]{
                GaussianBlur.weights(3f, 3), GaussianBlur.weights(25f, 25)}) {
            float sum = 0f;
            for (float w : weights) sum += w;
            assertEquals(1f, sum, 1e-4f);
        }
    }

    @Test public void impulseSpreadsSymmetrically() {
        int[] pixels = new int[21 * 21];
        Arrays.fill(pixels, 0xFF000000);
        int center = 10 * 21 + 10;
        pixels[center] = 0xFFFFFFFF;
        GaussianBlur.blur(pixels, 21, 21, 3f);
        for (int d = 1; d <= 3; d++) {
            assertEquals(pixels[(10 - d) * 21 + 10], pixels[(10 + d) * 21 + 10]);
            assertEquals(pixels[10 * 21 + 10 - d], pixels[10 * 21 + 10 + d]);
        }
        assertTrue("center stays the brightest", (pixels[center] & 0xFF) > (pixels[center + 1] & 0xFF));
    }

    @Test public void opaqueImageStaysOpaque() {
        int[] pixels = new int[32 * 16];
        for (int i = 0; i < pixels.length; i++) pixels[i] = 0xFF000000 | (i * 7919);
        GaussianBlur.blur(pixels, 32, 16, 5f);
        for (int pixel : pixels) assertEquals(0xFF, (pixel >>> 24) & 0xFF);
    }

    @Test public void transparencyStaysPremultiplied() {
        // Left half fully transparent, right half opaque white: every blurred color channel
        // must remain <= alpha, the invariant the original RenderScript blur also produced.
        int[] pixels = new int[20 * 10];
        for (int y = 0; y < 10; y++) {
            for (int x = 10; x < 20; x++) pixels[y * 20 + x] = 0xFFFFFFFF;
        }
        GaussianBlur.blur(pixels, 20, 10, 3f);
        for (int pixel : pixels) {
            int a = (pixel >>> 24) & 0xFF;
            assertTrue((pixel & 0xFF) <= a);
            assertTrue(((pixel >>> 8) & 0xFF) <= a);
            assertTrue(((pixel >>> 16) & 0xFF) <= a);
        }
        // And some alpha did spread into the transparent half.
        assertTrue(((pixels[5 * 20 + 9] >>> 24) & 0xFF) > 0);
    }

    @Test public void nonPositiveRadiusLeavesPixelsUntouched() {
        int[] pixels = new int[16 * 9];
        for (int i = 0; i < pixels.length; i++) pixels[i] = i * 1234567;
        int[] expected = pixels.clone();
        GaussianBlur.blur(pixels, 16, 9, 0f);
        GaussianBlur.blur(pixels, 16, 9, -5f);
        assertArrayEquals(expected, pixels);
    }

    @Test public void degenerateDimensionsAreHandled() {
        int[] row = new int[5];
        Arrays.fill(row, 0x7F112233);
        int[] expected = row.clone();
        GaussianBlur.blur(row, 1, 5, 3f);
        assertArrayEquals(expected, row);
        GaussianBlur.blur(row, 5, 1, 3f);
        assertArrayEquals(expected, row);
        GaussianBlur.blur(new int[1], 1, 1, 3f);
        GaussianBlur.blur(new int[0], 0, 0, 3f);
    }
}
