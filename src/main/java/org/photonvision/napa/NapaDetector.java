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

import java.util.ArrayList;
import java.util.List;

/**
 * A NAPA detector for one tag family. Corners and homographies use upstream AprilTag's conventions,
 * so detections can be handed to anything that takes AprilTag results. Load the napa_jni library
 * before creating one. Not thread-safe.
 */
public class NapaDetector implements AutoCloseable {
    /**
     * A detected tag.
     *
     * @param id tag ID
     * @param hamming payload bit errors corrected
     * @param decisionMargin detection confidence score; higher is stronger
     * @param corners 8 values as x, y pairs in upstream AprilTag's corner order, (0, 0) at the
     *     top-left pixel's corner
     * @param homography 3x3 row-major matrix mapping tag coordinates (-1 to 1) to image pixels
     */
    public record Detection(
            int id, int hamming, float decisionMargin, double[] corners, double[] homography) {
        /** {@return the tag center x coordinate in pixels} */
        public double centerX() {
            return homography[2];
        }

        /** {@return the tag center y coordinate in pixels} */
        public double centerY() {
            return homography[5];
        }
    }

    private static final int kMinTagPxLow = 8;
    private static final int kMinTagPxHigh = 30000;
    private static final int kMaxThreads = 16;

    // NAPA's default detection settings
    private static final int kMinContrast = 20;
    private static final int kMinBorderCells = 22;
    private static final int kSharpeningX100 = 25;

    // NAPA returns corners in OpenCV's order; upstream's p[k] is NAPA's corner kUpstreamOrder[k]
    private static final int[] kUpstreamOrder = {1, 0, 3, 2};

    private final String m_family;
    private final int m_maxHamming;
    private long m_handle;

    private int m_threads = 1;
    private int m_requestedThreads = 1;
    private boolean m_fitTagEdges = false;

    private double[] m_intrinsics;
    private double[] m_distortion;
    private int m_lensWidth;
    private int m_lensHeight;
    private boolean m_lensSet;

    /**
     * Creates a detector for one tag family.
     *
     * @param family tag family name, such as "tag36h11" or "tag16h5"
     * @throws IllegalArgumentException if NAPA doesn't support the family or native creation fails
     */
    public NapaDetector(String family) {
        m_maxHamming = NapaJNI.recommendedHamming(family);
        m_handle = m_maxHamming < 0 ? 0 : NapaJNI.create(family);
        if (m_handle == 0) {
            throw new IllegalArgumentException("NAPA can't detect " + family);
        }
        m_family = family;
    }

    /** {@return the tag family name} */
    public String getFamily() {
        return m_family;
    }

    /**
     * Sets how many threads {@link #detect} uses. If NAPA can't start them, it keeps the old count
     * and won't retry until a different count is requested.
     *
     * @param threads thread count, clamped to 1 to 16
     * @return false if the threads couldn't be started
     */
    public boolean setThreads(int threads) {
        threads = Math.clamp(threads, 1, kMaxThreads);
        if (threads == m_requestedThreads) {
            return threads == m_threads;
        }
        m_requestedThreads = threads;
        if (threads == m_threads || NapaJNI.setThreads(m_handle, threads) == 0) {
            m_threads = threads;
            return true;
        }
        return false;
    }

    /**
     * Sets whether {@link #detect} re-fits each tag's corners to all of its outer and interior edges.
     * Off by default. It is experimental, only works for tag36h11, and takes longer the more tags are
     * in view. Leave it off for a distorting lens that {@link #setLens} hasn't been given. Hamming
     * distances and decision margins are read again at the new corners, so they can change.
     *
     * @param fit true to re-fit corners
     * @return false if NAPA can't do it for this family; corners are then left as they are
     */
    public boolean setFitTagEdges(boolean fit) {
        boolean supported = m_family.equals("tag36h11");
        m_fitTagEdges = fit && supported;
        return !fit || supported;
    }

    /**
     * Fits tag edges through an OpenCV Brown-Conrady lens model for images of the calibrated size.
     * Images of any other size run without a lens.
     *
     * <p>The lens only straightens the edge fits. Corners still come back in the distorted image's
     * pixels, so undistort them before pose estimation.
     *
     * @param cameraMatrix 3x3 row-major camera matrix (9 elements)
     * @param distortion 4, 5, 8, 12, or 14 OpenCV distortion coefficients
     * @param width calibrated image width in pixels
     * @param height calibrated image height in pixels
     * @return false if NAPA can't use the lens; the detector then runs without one
     */
    public boolean setLens(double[] cameraMatrix, double[] distortion, int width, int height) {
        clearLens();
        if (cameraMatrix == null || cameraMatrix.length != 9 || distortion == null) {
            return false;
        }
        var k = cameraMatrix;
        m_intrinsics = new double[] {k[0], k[4], k[2], k[5], k[1]};
        m_distortion = distortion.clone();
        m_lensWidth = width;
        m_lensHeight = height;
        if (NapaJNI.setLens(m_handle, NapaJNI.kLensBrownConrady, m_intrinsics, m_distortion) != 0) {
            m_intrinsics = null;
            return false;
        }
        m_lensSet = true;
        return true;
    }

    /** Clears the lens so later detections run without one. */
    public void clearLens() {
        m_intrinsics = null;
        if (m_lensSet) {
            NapaJNI.setLens(m_handle, NapaJNI.kLensNone, null, null);
            m_lensSet = false;
        }
    }

    // A calibration only holds at its own resolution
    private void useLensFor(int width, int height) {
        boolean wanted = m_intrinsics != null && width == m_lensWidth && height == m_lensHeight;
        if (wanted == m_lensSet) {
            return;
        }
        if (wanted) {
            NapaJNI.setLens(m_handle, NapaJNI.kLensBrownConrady, m_intrinsics, m_distortion);
        } else {
            NapaJNI.setLens(m_handle, NapaJNI.kLensNone, null, null);
        }
        m_lensSet = wanted;
    }

    /**
     * Detects tags in an 8-bit grayscale image.
     *
     * @param dataAddr address of the first pixel
     * @param width image width in pixels
     * @param height image height in pixels
     * @param stride bytes from one row to the next
     * @param minTagPx smallest tag side to search for, in pixels, clamped to 8 to 30000. It is not a
     *     hard cutoff; smaller tags can still be found. NAPA searches in steps, so nearby values can
     *     give the same result.
     * @return at most 1024 tags
     * @throws IllegalStateException if the image is invalid or NAPA runs out of memory
     */
    public List<Detection> detect(long dataAddr, int width, int height, int stride, int minTagPx) {
        useLensFor(width, height);
        double[] values =
                NapaJNI.detect(
                        m_handle,
                        dataAddr,
                        width,
                        height,
                        stride,
                        Math.clamp(minTagPx, kMinTagPxLow, kMinTagPxHigh),
                        m_maxHamming,
                        kMinContrast,
                        kMinBorderCells,
                        kSharpeningX100,
                        m_fitTagEdges);
        if (values == null) {
            throw new IllegalStateException("NAPA failed on a " + width + "x" + height + " image");
        }

        var detections = new ArrayList<Detection>(values.length / NapaJNI.kValuesPerDetection);
        for (int i = 0; i < values.length; i += NapaJNI.kValuesPerDetection) {
            double[] corners = new double[8];
            for (int k = 0; k < 4; k++) {
                int offset = i + 3 + 2 * kUpstreamOrder[k];
                corners[2 * k] = values[offset] + 0.5;
                corners[2 * k + 1] = values[offset + 1] + 0.5;
            }
            double[] homography = homography(corners);
            if (homography == null) {
                continue;
            }
            detections.add(
                    new Detection(
                            (int) values[i], (int) values[i + 1], (float) values[i + 2], corners, homography));
        }
        return detections;
    }

    /**
     * Computes the 3x3 row-major homography mapping upstream AprilTag's tag corners (-1, 1), (1, 1),
     * (1, -1), and (-1, -1) to the given corners, scaled so its last entry is 1.
     *
     * @param corners 8 values as x, y pairs in upstream AprilTag's corner order
     * @return 9-element row-major matrix, or null if the corners don't form a quadrilateral
     */
    public static double[] homography(double[] corners) {
        double x0 = corners[0], y0 = corners[1];
        double x1 = corners[2], y1 = corners[3];
        double x2 = corners[4], y2 = corners[5];
        double x3 = corners[6], y3 = corners[7];

        // Heckbert's unit square to quad: (0, 0), (1, 0), (1, 1), (0, 1) go to p0 to p3
        double sx = x0 - x1 + x2 - x3;
        double sy = y0 - y1 + y2 - y3;
        double dx1 = x1 - x2, dx2 = x3 - x2;
        double dy1 = y1 - y2, dy2 = y3 - y2;
        double den = dx1 * dy2 - dx2 * dy1;
        double g = (sx * dy2 - dx2 * sy) / den;
        double h = (dx1 * sy - sx * dy1) / den;
        double[] square = {
            x1 - x0 + g * x1, x3 - x0 + h * x3, x0, y1 - y0 + g * y1, y3 - y0 + h * y3, y0, g, h, 1
        };

        // Then tag coordinates to the square: s = (u + 1) / 2, t = (1 - v) / 2
        double[] result = new double[9];
        for (int row = 0; row < 3; row++) {
            double a = square[3 * row];
            double b = square[3 * row + 1];
            double c = square[3 * row + 2];
            result[3 * row] = a / 2;
            result[3 * row + 1] = -b / 2;
            result[3 * row + 2] = (a + b) / 2 + c;
        }
        double scale = result[8];
        for (int i = 0; i < 9; i++) {
            result[i] /= scale;
            if (!Double.isFinite(result[i])) {
                return null;
            }
        }
        return result;
    }

    @Override
    public void close() {
        if (m_handle != 0) {
            NapaJNI.destroy(m_handle);
            m_handle = 0;
        }
    }
}
