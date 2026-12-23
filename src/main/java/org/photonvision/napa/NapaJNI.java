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

/**
 * Raw JNI bindings for NAPA's AprilTag detector (https://github.com/zwatx/NAPA). Load the {@code
 * napa_jni} native library before calling these methods. A handle is not thread-safe; use one per
 * camera.
 */
public final class NapaJNI {
    /**
     * Number of array elements per tag returned by {@link #detect} (ID, hamming, decision margin, and
     * 8 corner coordinates).
     */
    public static final int kValuesPerDetection = 11;

    /** No-lens model for {@link #setLens}; tag edges are fitted directly in image pixels. */
    public static final int kLensNone = 0;

    /** OpenCV Brown-Conrady lens model for {@link #setLens}. */
    public static final int kLensBrownConrady = 1;

    /** OpenCV fisheye ({@code cv::fisheye}) lens model for {@link #setLens}. */
    public static final int kLensFisheye = 2;

    private NapaJNI() {}

    /**
     * Creates a detector for one tag family.
     *
     * @param family the family's name, such as "tag36h11" or "tag16h5"
     * @return a handle, or 0 if the family is unknown or memory runs out
     */
    public static native long create(String family);

    /**
     * Returns the default number of payload bit errors NAPA corrects for a family. Families with
     * close codes, such as tag16h5, correct bits past their safe limit only if those were the least
     * certain readings.
     *
     * @param family tag family name, such as "tag36h11"
     * @return the bit count, or -1 if the family is unknown
     */
    public static native int recommendedHamming(String family);

    /**
     * Frees a detector and its worker threads.
     *
     * @param handle a handle from {@link #create}, or 0
     */
    public static native void destroy(long handle);

    /**
     * Sets how many threads one {@link #detect} call may use, counting the calling thread plus {@code
     * threads - 1} worker threads owned by the detector. Results are identical at every count; only
     * latency changes.
     *
     * @param handle a handle from {@link #create}
     * @param threads number of threads, 1 to 16
     * @return 0 on success, -1 if the count is invalid, or -2 if the threads couldn't be started (the
     *     previous setting stays)
     */
    public static native int setThreads(long handle, int threads);

    /**
     * Sets the camera lens model using OpenCV calibration conventions. Tag sides are fitted as
     * straight lines through the lens and corners are mapped back to distorted pixel coordinates; the
     * image is not remapped.
     *
     * @param handle a handle from {@link #create}
     * @param model {@link #kLensNone} to clear the lens, {@link #kLensBrownConrady}, or {@link
     *     #kLensFisheye}
     * @param intrinsics fx, fy, cx, cy, and skew (K[0][1], used only by {@link #kLensFisheye}); may
     *     be null with {@link #kLensNone}
     * @param coefficients 4, 5, 8, 12, or 14 OpenCV distortion coefficients (tilt terms 0) for {@link
     *     #kLensBrownConrady}, or 4 {@code cv::fisheye} coefficients for {@link #kLensFisheye}; may
     *     be null with {@link #kLensNone}
     * @return 0 on success, or -1 if the lens parameters are invalid
     */
    public static native int setLens(
            long handle, int model, double[] intrinsics, double[] coefficients);

    /**
     * Detects tags in an 8-bit grayscale image. At most 1024 tags are returned; any beyond that are
     * dropped.
     *
     * @param handle a handle from {@link #create}
     * @param dataAddr address of the image's first pixel
     * @param width image width in pixels
     * @param height image height in pixels
     * @param stride bytes from one row to the next
     * @param minTagPx smallest black-square side, in pixels, NAPA is guaranteed to find (8 to 30000).
     *     Smaller tags can still be found. NAPA searches in steps, so nearby values can give the same
     *     result.
     * @param maxHamming payload bit errors to correct (0 to 3), capped by the family
     * @param minContrast gray levels between a tag's black and its white quiet zone (1 to 255)
     * @param minBorderCells dark border cells required, out of 28 (0 to 28)
     * @param sharpeningX100 cell sharpening strength times 100 (0 to 100); upstream AprilTag uses 25
     * @param fitTagEdges whether to re-fit each tag's corners to all of its outer and interior edges;
     *     experimental, and invalid for every family but tag36h11
     * @return flat array of {@link #kValuesPerDetection} values per tag, with corners as x, y pairs
     *     in OpenCV's order and (0, 0) at the center of the top-left pixel; null if the image or
     *     parameters are invalid or NAPA runs out of memory (a failed Java allocation throws {@link
     *     OutOfMemoryError})
     */
    public static native double[] detect(
            long handle,
            long dataAddr,
            int width,
            int height,
            int stride,
            int minTagPx,
            int maxHamming,
            int minContrast,
            int minBorderCells,
            int sharpeningX100,
            boolean fitTagEdges);
}
