/*
 * Copyright (C) 2026 Zachary Wilson (FRC 2468).
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package org.photonvision.napa;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.photonvision.napa.NapaJNITest.kCell;
import static org.photonvision.napa.NapaJNITest.kHeight;
import static org.photonvision.napa.NapaJNITest.kLeft;
import static org.photonvision.napa.NapaJNITest.kMinTagPx;
import static org.photonvision.napa.NapaJNITest.kStride;
import static org.photonvision.napa.NapaJNITest.kTop;
import static org.photonvision.napa.NapaJNITest.kWidth;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

public class NapaDetectorTest {
    private static final double[][] kTagPoints = {{-1, 1}, {1, 1}, {1, -1}, {-1, -1}};

    // A lens with enough barrel distortion to move the corners
    private static final double[] kCameraMatrix = {
        200, 0, kWidth / 2.0, 0, 200, kHeight / 2.0, 0, 0, 1
    };
    private static final double[] kDistortion = {-0.3, 0.1, 0, 0, 0};

    private Arena m_arena;
    private MemorySegment m_image;
    private NapaDetector m_detector;

    @BeforeAll
    static void loadLibrary() {
        NapaJNITest.loadLibrary();
    }

    @BeforeEach
    void setup() {
        m_arena = Arena.ofConfined();
        m_image = NapaJNITest.drawTag(m_arena, 0);
        m_detector = new NapaDetector("tag36h11");
    }

    @AfterEach
    void teardown() {
        m_detector.close();
        m_arena.close();
    }

    private List<NapaDetector.Detection> detect(int width) {
        return m_detector.detect(m_image.address(), width, kHeight, kStride, kMinTagPx);
    }

    private static void assertMapsTagPoints(double[] corners, double[] h) {
        for (int k = 0; k < 4; k++) {
            double u = kTagPoints[k][0];
            double v = kTagPoints[k][1];
            double w = h[6] * u + h[7] * v + h[8];
            assertEquals(corners[2 * k], (h[0] * u + h[1] * v + h[2]) / w, 1e-9);
            assertEquals(corners[2 * k + 1], (h[3] * u + h[4] * v + h[5]) / w, 1e-9);
        }
        assertEquals(1, h[8]);
    }

    @Test
    void testFindsTheTag() {
        var detections = detect(kWidth);
        assertEquals(1, detections.size());
        var tag = detections.get(0);
        assertEquals(0, tag.id());
        assertEquals(0, tag.hamming());
        assertTrue(tag.decisionMargin() > 0);
        assertMapsTagPoints(tag.corners(), tag.homography());
        // The black square spans 8 cells, and pixel (x, y) covers x to x + 1
        assertEquals(kLeft + 4 * kCell, tag.centerX(), 0.25);
        assertEquals(kTop + 4 * kCell, tag.centerY(), 0.25);
    }

    @Test
    void testHomography() {
        double[] square = {100.5, 300.5, 300.5, 300.5, 300.5, 100.5, 100.5, 100.5};
        double[] h = NapaDetector.homography(square);
        assertMapsTagPoints(square, h);
        assertEquals(200.5, h[2], 1e-9);
        assertEquals(200.5, h[5], 1e-9);

        double[] perspective = {12, 210, 260, 190, 230, 40, 30, 15};
        assertMapsTagPoints(perspective, NapaDetector.homography(perspective));

        assertNull(NapaDetector.homography(new double[] {5, 5, 5, 5, 5, 5, 5, 5}));
    }

    @Test
    void testLensOnlyAtItsResolution() {
        double[] plain = detect(kWidth).get(0).corners();
        double[] narrowPlain = detect(kWidth - 8).get(0).corners();

        assertTrue(m_detector.setLens(kCameraMatrix, kDistortion, kWidth, kHeight));
        double[] throughLens = detect(kWidth).get(0).corners();
        boolean moved = false;
        for (int i = 0; i < 8; i++) {
            moved |= Math.abs(throughLens[i] - plain[i]) > 0.1;
        }
        assertTrue(moved);

        assertArrayEquals(narrowPlain, detect(kWidth - 8).get(0).corners());
        assertArrayEquals(throughLens, detect(kWidth).get(0).corners());

        m_detector.clearLens();
        assertArrayEquals(plain, detect(kWidth).get(0).corners());
    }

    @Test
    void testCornersUseUpstreamConventions() {
        // The drawn tag is the official artwork turned 180 degrees, so upstream's first corner
        // (the artwork's bottom-left) is the image's top-right
        double right = kLeft + 8 * kCell;
        double bottom = kTop + 8 * kCell;
        double[] expected = {right, kTop, kLeft, kTop, kLeft, bottom, right, bottom};
        assertArrayEquals(expected, detect(kWidth).get(0).corners(), 0.25);
    }

    @Test
    void testMinTagPxIsClamped() {
        assertEquals(1, m_detector.detect(m_image.address(), kWidth, kHeight, kStride, 0).size());
        assertTrue(
                m_detector
                        .detect(m_image.address(), kWidth, kHeight, kStride, Integer.MAX_VALUE)
                        .isEmpty());
    }

    @Test
    void testBadLens() {
        double[] plain = detect(kWidth).get(0).corners();
        assertFalse(m_detector.setLens(kCameraMatrix, new double[3], kWidth, kHeight));
        assertFalse(m_detector.setLens(new double[4], kDistortion, kWidth, kHeight));
        assertFalse(m_detector.setLens(null, null, kWidth, kHeight));
        assertArrayEquals(plain, detect(kWidth).get(0).corners());
    }

    @Test
    void testThreads() {
        double[] serial = detect(kWidth).get(0).corners();
        assertTrue(m_detector.setThreads(4));
        assertArrayEquals(serial, detect(kWidth).get(0).corners());
        assertTrue(m_detector.setThreads(100));
        assertTrue(m_detector.setThreads(0));
    }

    // Draws tag 0 turned by 0.2 radians and overexposed: clipped whites spread over the pixels its
    // edges cross, so the black square looks smaller than it is. Returns its true corners in
    // upstream AprilTag's order.
    private double[] drawOverexposedTag() {
        final int samples = 8; // per pixel, each way
        double cos = Math.cos(0.2);
        double sin = Math.sin(0.2);
        double centerX = kWidth / 2.0 + 0.3;
        double centerY = kHeight / 2.0 + 0.2;
        for (int y = 0; y < kHeight; y++) {
            for (int x = 0; x < kWidth; x++) {
                int white = 0;
                for (int i = 0; i < samples * samples; i++) {
                    double dx = x + (i % samples + 0.5) / samples - centerX;
                    double dy = y + (i / samples + 0.5) / samples - centerY;
                    int cellX = (int) Math.floor((cos * dx + sin * dy) / kCell + 4);
                    int cellY = (int) Math.floor((cos * dy - sin * dx) / kCell + 4);
                    white += NapaJNITest.isWhite(cellX, cellY) ? 1 : 0;
                }
                int value = Math.min(255, 20 + 400 * white / (samples * samples));
                m_image.set(ValueLayout.JAVA_BYTE, (long) y * kStride + x, (byte) value);
            }
        }

        double half = 4 * kCell;
        double[][] square = {{half, -half}, {-half, -half}, {-half, half}, {half, half}};
        double[] corners = new double[8];
        for (int k = 0; k < 4; k++) {
            corners[2 * k] = centerX + cos * square[k][0] - sin * square[k][1];
            corners[2 * k + 1] = centerY + sin * square[k][0] + cos * square[k][1];
        }
        return corners;
    }

    private static double worstError(double[] expected, double[] corners) {
        double worst = 0;
        for (int i = 0; i < 8; i += 2) {
            double error = Math.hypot(corners[i] - expected[i], corners[i + 1] - expected[i + 1]);
            worst = Math.max(worst, error);
        }
        return worst;
    }

    @Test
    void testFitTagEdges() {
        double[] expected = drawOverexposedTag();
        double[] plain = detect(kWidth).get(0).corners();
        assertTrue(worstError(expected, plain) > 0.05);

        assertTrue(m_detector.setFitTagEdges(true));
        assertTrue(worstError(expected, detect(kWidth).get(0).corners()) < 0.02);

        assertTrue(m_detector.setFitTagEdges(false));
        assertArrayEquals(plain, detect(kWidth).get(0).corners());
    }

    @Test
    void testFitTagEdgesNeedsTag36h11() {
        try (var detector = new NapaDetector("tag16h5")) {
            assertFalse(detector.setFitTagEdges(true));
            // NAPA rejects the whole call if asked to fit another family
            detector.detect(m_image.address(), kWidth, kHeight, kStride, kMinTagPx);
        }
    }

    @Test
    void testErrors() {
        assertThrows(IllegalArgumentException.class, () -> new NapaDetector("tag99h99"));
        assertThrows(IllegalArgumentException.class, () -> new NapaDetector(null));
        assertThrows(
                IllegalStateException.class, () -> m_detector.detect(0, kWidth, kHeight, kStride, 16));
        m_detector.close();
        assertThrows(IllegalStateException.class, () -> detect(kWidth));
    }
}
