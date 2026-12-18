package com.dost.driver;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Invariants of the sphere-projection eye placement pipeline: morph
 * is a true blend, the face sits turned (not centred), gaze/pointer
 * translate without foreshortening, lid compresses about a fixed
 * centre (and overshoots), wink touches one eye, boost enlarges,
 * and the span constraint keeps sampled points inside the outline.
 * Cell-by-cell calibration against the control build is recorded in
 * docs/EYE-AUDIT.zh-CN.md.
 */
public class EyeGeometryTest {

    private static final float FC = GrokBotData.FACE_CENTER;
    private static final float BODY_SCALE = 210f / 228.541f;

    /** Circle outline of radius 105 around the face centre. */
    private static float[][] circle() {
        float[][] out = new float[96][2];
        for (int i = 0; i < 96; i++) {
            double a = 2 * Math.PI * i / 96;
            out[i][0] = FC + 105f * (float) Math.cos(a);
            out[i][1] = FC + 105f * (float) Math.sin(a);
        }
        return out;
    }

    private static EyeGeometry.Result place(float[][][] rings,
                                            float gazeX, float gazeY,
                                            float pointerX, float pointerY,
                                            boolean hasPointer,
                                            float blink, float boost,
                                            float morphT, int winkEye,
                                            float winkFrac) {
        return EyeGeometry.place(rings, FC, 1f, 1f, 1f, BODY_SCALE,
                gazeX, gazeY, pointerX, pointerY, hasPointer,
                blink, boost, morphT, winkEye, winkFrac,
                false, 0L, circle());
    }

    private static EyeGeometry.Result rest(int expr) {
        return place(GrokBotData.EXPRESSIONS[expr], 0, 0, 0, 0, false,
                1f, 1f, 1f, -1, 0f);
    }

    private static float[] centroid(float[][] ring) {
        float x = 0, y = 0;
        for (float[] p : ring) { x += p[0]; y += p[1]; }
        return new float[] {x / ring.length, y / ring.length};
    }

    private static float width(float[][] ring) {
        float lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE;
        for (float[] p : ring) { lo = Math.min(lo, p[0]); hi = Math.max(hi, p[0]); }
        return hi - lo;
    }

    private static float height(float[][] ring) {
        float lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE;
        for (float[] p : ring) { lo = Math.min(lo, p[1]); hi = Math.max(hi, p[1]); }
        return hi - lo;
    }

    @Test
    public void morphIsTrueBlend() {
        float[][][] from = GrokBotData.EXPRESSIONS[0];
        float[][][] to = GrokBotData.EXPRESSIONS[8];
        float[][][] out = new float[2][48][2];
        EyeGeometry.lerpRings(from, to, 0.5f, out);
        for (int e = 0; e < 2; e++)
            for (int i = 0; i < 48; i++)
                for (int a = 0; a < 2; a++)
                    assertEquals((from[e][i][a] + to[e][i][a]) / 2f,
                            out[e][i][a], 0.001f);
        assertEquals(1f, EyeGeometry.pulse(0f), 0.001f);
        assertEquals(1f, EyeGeometry.pulse(1f), 0.001f);
        assertEquals(1.07f, EyeGeometry.pulse(0.5f), 0.001f);
    }

    @Test
    public void faceSitsTurnedNotCentred() {
        // expr0 midpoint is right and above the body centre (turned
        // head), matching the control build's pose.
        EyeGeometry.Result r = rest(0);
        float midX = (centroid(r.points[0])[0] + centroid(r.points[1])[0]) / 2f;
        float midY = (centroid(r.points[0])[1] + centroid(r.points[1])[1]) / 2f;
        assertTrue("midX " + midX, midX > FC + 25f);
        assertTrue("midY " + midY, midY < FC - 15f);
        assertTrue(r.visible[0] && r.visible[1]);
    }

    @Test
    public void gazeTranslatesWithoutForeshortening() {
        EyeGeometry.Result centre = rest(0);
        EyeGeometry.Result right = place(GrokBotData.EXPRESSIONS[0],
                EyeGeometry.GAZE_X, 0, 0, 0, false, 1f, 1f, 1f, -1, 0f);
        EyeGeometry.Result down = place(GrokBotData.EXPRESSIONS[0],
                0, EyeGeometry.GAZE_Y, 0, 0, false, 1f, 1f, 1f, -1, 0f);
        for (int e = 0; e < 2; e++) {
            float dx = centroid(right.points[e])[0]
                    - centroid(centre.points[e])[0];
            float dy = centroid(down.points[e])[1]
                    - centroid(centre.points[e])[1];
            // Native gaze units, gap stretch, then body scale.
            assertEquals(EyeGeometry.GAZE_X * 1.18f * BODY_SCALE, dx, 0.5f);
            assertEquals(EyeGeometry.GAZE_Y * BODY_SCALE, dy, 0.5f);
            assertEquals(width(centre.points[e]),
                    width(right.points[e]), 0.01f);
            assertEquals(height(centre.points[e]),
                    height(right.points[e]), 0.01f);
        }
    }

    @Test
    public void pointerWeightsGazeDown() {
        EyeGeometry.Result pointerOnly = place(GrokBotData.EXPRESSIONS[0],
                0, 0, EyeGeometry.POINTER_X, 0, true, 1f, 1f, 1f, -1, 0f);
        EyeGeometry.Result pointerAndGaze = place(GrokBotData.EXPRESSIONS[0],
                EyeGeometry.GAZE_X, 0, EyeGeometry.POINTER_X, 0, true,
                1f, 1f, 1f, -1, 0f);
        float dx = centroid(pointerAndGaze.points[0])[0]
                - centroid(pointerOnly.points[0])[0];
        assertEquals(EyeGeometry.GAZE_X * 0.2f * 1.18f * BODY_SCALE,
                dx, 0.5f);
    }

    @Test
    public void blinkCompressesAboutFixedCentreAndOvershoots() {
        EyeGeometry.Result open = rest(0);
        EyeGeometry.Result half = place(GrokBotData.EXPRESSIONS[0],
                0, 0, 0, 0, false, 0.5f, 1f, 1f, -1, 0f);
        EyeGeometry.Result over = place(GrokBotData.EXPRESSIONS[0],
                0, 0, 0, 0, false, 1.08f, 1f, 1f, -1, 0f);
        for (int e = 0; e < 2; e++) {
            assertEquals(centroid(open.points[e])[0],
                    centroid(half.points[e])[0], 0.01f);
            assertEquals(centroid(open.points[e])[1],
                    centroid(half.points[e])[1], 0.01f);
            assertTrue(height(half.points[e]) < height(open.points[e]));
            assertTrue(height(over.points[e]) > height(open.points[e]));
        }
    }

    @Test
    public void winkTouchesOneEyeOnly() {
        EyeGeometry.Result open = rest(0);
        EyeGeometry.Result wink = place(GrokBotData.EXPRESSIONS[0],
                0, 0, 0, 0, false, 1f, 1f, 1f, 1, 0.42f);
        assertEquals(height(open.points[0]), height(wink.points[0]), 0.01f);
        assertTrue(height(wink.points[1]) < height(open.points[1]) * 0.2f);
    }

    @Test
    public void boostEnlargesEyes() {
        EyeGeometry.Result plain = rest(3);
        EyeGeometry.Result boosted = place(GrokBotData.EXPRESSIONS[3],
                0, 0, 0, 0, false, 1f, 1.15f, 1f, -1, 0f);
        for (int e = 0; e < 2; e++)
            assertTrue(width(boosted.points[e]) > width(plain.points[e]));
    }

    @Test
    public void spanKeepsSampledPointsInsideOutline() {
        // expr16 hugs the left rim; sampled points stay inside the
        // standard circle (no inset, rim-hugging is the pose).
        EyeGeometry.Result r = rest(16);
        float[][] outline = circle();
        for (int e = 0; e < 2; e++)
            for (int i = 0; i < 48; i += 2) {
                float[] span = EyeGeometry.spanAt(outline, FC,
                        r.points[e][i][1]);
                assertTrue("point outside span",
                        r.points[e][i][0] >= span[0] - 0.5f
                                && r.points[e][i][0] <= span[1] + 0.5f);
            }
    }
}
