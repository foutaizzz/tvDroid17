package com.tvdroid17;

import android.graphics.Bitmap;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;

/**
 * Raw pixel access for blurring. The buffer copy methods move the stored bytes verbatim,
 * unlike getPixels/setPixels which premultiply colors on a premultiplied bitmap and would
 * darken semi-transparent captures. This is the exact data RenderScript allocations saw.
 */
final class BitmapPixels {
    private BitmapPixels() { }

    /** Dense row-major pixel words of the bitmap, whatever its row stride is. */
    static int[] read(Bitmap bitmap) {
        int width = bitmap.getWidth(), height = bitmap.getHeight();
        int stride = bitmap.getRowBytes() / 4;
        ByteBuffer raw = ByteBuffer.allocate(bitmap.getByteCount()).order(ByteOrder.nativeOrder());
        bitmap.copyPixelsToBuffer(raw);
        raw.rewind(); // copyPixelsToBuffer advances the buffer's position.
        IntBuffer ints = raw.asIntBuffer();
        int[] pixels = new int[width * height];
        if (stride == width) {
            ints.get(pixels);
        } else {
            for (int y = 0; y < height; y++) {
                ints.position(y * stride);
                ints.get(pixels, y * width, width);
            }
        }
        return pixels;
    }

    static void write(Bitmap bitmap, int[] pixels) {
        int width = bitmap.getWidth(), height = bitmap.getHeight();
        int stride = bitmap.getRowBytes() / 4;
        ByteBuffer raw = ByteBuffer.allocate(bitmap.getByteCount()).order(ByteOrder.nativeOrder());
        IntBuffer ints = raw.asIntBuffer();
        if (stride == width) {
            ints.put(pixels);
        } else {
            for (int y = 0; y < height; y++) {
                ints.position(y * stride);
                ints.put(pixels, y * width, width);
            }
        }
        bitmap.copyPixelsFromBuffer(raw);
    }
}
