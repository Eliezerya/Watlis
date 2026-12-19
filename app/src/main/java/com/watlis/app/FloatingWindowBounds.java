package com.watlis.app;

/** Pure geometry in screen pixels. Resizing never touches reading data. */
final class FloatingWindowBounds {
    static final int LEFT = 1, TOP = 2, RIGHT = 4, BOTTOM = 8;
    final float x, y, width, height;
    FloatingWindowBounds(float x, float y, float width, float height) {
        this.x = x; this.y = y; this.width = width; this.height = height;
    }
    FloatingWindowBounds fit(FloatingWindowBounds area, float density) {
        boolean portrait = height > width;
        float w = limit(width, Math.min((portrait ? 32 : 96) * density, area.width), area.width);
        float h = limit(height, Math.min((portrait ? 96 : 32) * density, area.height), area.height);
        return new FloatingWindowBounds(limit(x, area.x, area.x + area.width - w),
                limit(y, area.y, area.y + area.height - h), w, h);
    }
    FloatingWindowBounds scale(float factor, FloatingWindowBounds area, float density) {
        if (!Float.isFinite(factor) || factor <= 0) return this;
        boolean portrait = height > width;
        float minimum = Math.max((portrait ? 32 : 96) * density / width, (portrait ? 96 : 32) * density / height);
        float maximum = Math.min(area.width / width, area.height / height);
        factor = limit(factor, Math.min(minimum, maximum), maximum);
        float w = width * factor, h = height * factor;
        return new FloatingWindowBounds(x + (width - w) / 2, y + (height - h) / 2, w, h).fit(area, density);
    }
    FloatingWindowBounds edge(int edges, float dx, float dy, FloatingWindowBounds area, float density) {
        if (!Float.isFinite(dx) || !Float.isFinite(dy)) return this;
        float w = width + ((edges & LEFT) != 0 ? -dx : (edges & RIGHT) != 0 ? dx : 0);
        float h = height + ((edges & TOP) != 0 ? -dy : (edges & BOTTOM) != 0 ? dy : 0);
        boolean portrait = h > w;
        float maxW = (edges & LEFT) != 0 ? x + width - area.x : area.x + area.width - x;
        float maxH = (edges & TOP) != 0 ? y + height - area.y : area.y + area.height - y;
        w = limit(w, Math.min((portrait ? 32 : 96) * density, maxW), maxW);
        h = limit(h, Math.min((portrait ? 96 : 32) * density, maxH), maxH);
        return new FloatingWindowBounds((edges & LEFT) != 0 ? x + width - w : x,
                (edges & TOP) != 0 ? y + height - h : y, w, h).fit(area, density);
    }
    private static float limit(float value, float min, float max) {
        return Math.max(min, Math.min(Float.isFinite(value) ? value : min, max));
    }
}
