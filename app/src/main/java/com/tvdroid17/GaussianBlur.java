package com.tvdroid17;

/**
 * Separable Gaussian blur over the raw premultiplied pixel words of an ARGB bitmap.
 *
 * Replaces RenderScript's ScriptIntrinsicBlur (deprecated in Android 12) with the same
 * radius convention: the kernel spans 2 * round(radius) + 1 samples with sigma = radius / 3,
 * the weights are normalized to sum to one, and edge pixels are clamped.
 *
 * Each pixel is processed as four independent byte channels of its raw 32-bit word, exactly
 * as RenderScript read the same buffer, so no alpha (un)premultiply conversion is applied and
 * the in-memory channel order is irrelevant. No Android types: unit-tested on the JVM.
 */
final class GaussianBlur {
    private GaussianBlur() { }

    static void blur(int[] pixels, int width, int height, float radius) {
        if (radius <= 0f || width <= 0 || height <= 0 || pixels.length < width * height) return;
        int reach = Math.min(Math.round(radius), Math.max(width, height) - 1);
        if (reach <= 0) return;
        float[] weights = weights(radius, reach);
        int[] temp = new int[width * height];
        horizontal(pixels, temp, width, height, weights, reach);
        vertical(temp, pixels, width, height, weights, reach);
    }

    static float[] weights(float radius, int reach) {
        double sigma = radius / 3.0;
        float[] weights = new float[reach * 2 + 1];
        double total = 0.0;
        for (int i = 0; i < weights.length; i++) {
            double distance = i - reach;
            weights[i] = (float) Math.exp(-0.5 * distance * distance / (sigma * sigma));
            total += weights[i];
        }
        for (int i = 0; i < weights.length; i++) weights[i] /= total;
        return weights;
    }

    private static void horizontal(int[] source, int[] target, int width, int height,
                                   float[] weights, int reach) {
        for (int y = 0; y < height; y++) {
            int row = y * width;
            for (int x = 0; x < width; x++) {
                float c0 = 0f, c1 = 0f, c2 = 0f, c3 = 0f;
                for (int k = -reach; k <= reach; k++) {
                    int xx = x + k;
                    if (xx < 0) xx = 0;
                    else if (xx >= width) xx = width - 1;
                    int v = source[row + xx];
                    float w = weights[k + reach];
                    c0 += (v & 0xFF) * w;
                    c1 += ((v >>> 8) & 0xFF) * w;
                    c2 += ((v >>> 16) & 0xFF) * w;
                    c3 += ((v >>> 24) & 0xFF) * w;
                }
                target[row + x] = pack(c0, c1, c2, c3);
            }
        }
    }

    private static void vertical(int[] source, int[] target, int width, int height,
                                 float[] weights, int reach) {
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                float c0 = 0f, c1 = 0f, c2 = 0f, c3 = 0f;
                for (int k = -reach; k <= reach; k++) {
                    int yy = y + k;
                    if (yy < 0) yy = 0;
                    else if (yy >= height) yy = height - 1;
                    int v = source[yy * width + x];
                    float w = weights[k + reach];
                    c0 += (v & 0xFF) * w;
                    c1 += ((v >>> 8) & 0xFF) * w;
                    c2 += ((v >>> 16) & 0xFF) * w;
                    c3 += ((v >>> 24) & 0xFF) * w;
                }
                target[y * width + x] = pack(c0, c1, c2, c3);
            }
        }
    }

    private static int pack(float c0, float c1, float c2, float c3) {
        return clamp(Math.round(c0)) | (clamp(Math.round(c1)) << 8)
                | (clamp(Math.round(c2)) << 16) | (clamp(Math.round(c3)) << 24);
    }

    private static int clamp(int channel) {
        return channel < 0 ? 0 : Math.min(channel, 255);
    }
}
