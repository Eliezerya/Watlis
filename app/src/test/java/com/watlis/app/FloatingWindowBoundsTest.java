package com.watlis.app;

import org.junit.Test;
import static org.junit.Assert.*;

public class FloatingWindowBoundsTest {
    private final FloatingWindowBounds area = new FloatingWindowBounds(8, 24, 384, 720);
    @Test public void pinchPreservesShapeAndClampsAtBothLimits() {
        FloatingWindowBounds start = new FloatingWindowBounds(40, 60, 248, 64);
        FloatingWindowBounds tiny = start.scale(.01f, area, 1);
        assertEquals(32, tiny.height, .01); assertEquals(124, tiny.width, .01);
        assertEquals(start.x + start.width / 2, tiny.x + tiny.width / 2, .01);
        FloatingWindowBounds large = start.scale(100, area, 1);
        assertEquals(area.width, large.width, .01); inside(large);
    }
    @Test public void eachEdgeKeepsItsOppositeAnchor() {
        FloatingWindowBounds start = new FloatingWindowBounds(100, 100, 180, 100);
        FloatingWindowBounds left = start.edge(FloatingWindowBounds.LEFT, 30, 0, area, 1);
        assertEquals(280, left.x + left.width, .01); assertEquals(130, left.x, .01);
        FloatingWindowBounds top = start.edge(FloatingWindowBounds.TOP, 0, 20, area, 1);
        assertEquals(200, top.y + top.height, .01); assertEquals(120, top.y, .01);
        assertEquals(220, start.edge(FloatingWindowBounds.RIGHT, 40, 0, area, 1).width, .01);
        assertEquals(140, start.edge(FloatingWindowBounds.BOTTOM, 0, 40, area, 1).height, .01);
    }
    @Test public void edgesSwitchOrientationAndReachCompactSizes() {
        FloatingWindowBounds start = new FloatingWindowBounds(40, 60, 96, 32);
        FloatingWindowBounds portrait = start.edge(FloatingWindowBounds.BOTTOM, 0, 150, area, 1);
        assertTrue(portrait.height > portrait.width);
        FloatingWindowBounds narrow = portrait.edge(FloatingWindowBounds.RIGHT, -1000, 0, area, 1);
        assertEquals(32, narrow.width, .01);
        FloatingWindowBounds landscape = narrow.edge(FloatingWindowBounds.RIGHT, 260, 0, area, 1);
        assertTrue(landscape.width > landscape.height); inside(landscape);
    }
    @Test public void extremeCornersOffscreenAndBadNumbersStayBounded() {
        for (float value : new float[]{-10000, -500, 0, 80, 500, 10000}) {
            FloatingWindowBounds start = new FloatingWindowBounds(50, 60, 180, 100);
            for (int edge : new int[]{1, 2, 4, 8, 3, 6, 9, 12}) inside(start.edge(edge, value, -value, area, 1));
        }
        inside(new FloatingWindowBounds(Float.NaN, Float.POSITIVE_INFINITY, Float.NaN, Float.NEGATIVE_INFINITY).fit(area, 1));
    }
    @Test public void smallerDisplayAndDensityChangesCannotStrandWindow() {
        FloatingWindowBounds small = new FloatingWindowBounds(5, 10, 80, 50);
        FloatingWindowBounds fitted = new FloatingWindowBounds(1000, 900, 400, 100).fit(small, 3);
        assertEquals(5, fitted.x, .01); assertEquals(10, fitted.y, .01); assertEquals(80, fitted.width, .01); assertEquals(50, fitted.height, .01);
    }
    private void inside(FloatingWindowBounds value) {
        assertTrue(value.width > 0 && value.height > 0); assertTrue(value.x >= area.x && value.y >= area.y);
        assertTrue(value.x + value.width <= area.x + area.width + .01 && value.y + value.height <= area.y + area.height + .01);
    }
}
