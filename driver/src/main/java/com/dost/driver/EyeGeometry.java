package com.dost.driver;

/**
 * Eye placement geometry for the built-in expression ball, kept as a
 * pure function layer between the expression data
 * ({@link GrokBotData}) and the Canvas renderer in {@link FloatingUi}.
 * The picker preview in app-ui (BallAppearance.kt) mirrors this exact
 * formula and constants; the two modules share no dependency, so keep
 * them in step by hand.
 *
 * <p>The model is a turned head on a sphere, in layers:
 * <ol>
 *   <li><b>Morph</b> happens in native ring coordinates as a single
 *       scalar interpolation between a snapshot of the current rings
 *       and the target expression, with a small scale pulse peaking
 *       mid-morph. One shared parameter means every point travels
 *       the same fraction of its path, so the ring shape is never
 *       warped by per-point timing differences.</li>
 *   <li><b>Sphere projection.</b> Each eye centre is read as a point
 *       on the unit sphere around the face centre and rotated by
 *       the head turn (one relative rotation, axis-angle below).
 *       The rotated point gives the placed centre: the face sits
 *       turned, not centred, and expressions authored at the edge
 *       of the face wrap toward the rim instead of sliding flat.</li>
 *   <li><b>Per-eye affine.</b> The Jacobian of that rotation at the
 *       eye centre (tangent frame of the sphere, pushed through
 *       the turn) is the eye's local transform, so curvature,
 *       foreshortening and tilt come from where the eye sits on
 *       the sphere, not from a fixed pose rotation. Eye width and
 *       height scale separately, and an inter-eye gap cap shrinks
 *       both eyes rather than letting them overlap when a morph
 *       brings the centres close.</li>
 *   <li><b>Lid</b> (blink / wink / resting lid) scales the eye's
 *       local vertical axis inside the same affine; values above
 *       1 overshoot open. The centre does not move.</li>
 *   <li><b>Gaze and pointer</b> translate the placed centre in
 *       native units (gaze full deflection {@link #GAZE_X} /
 *       {@link #GAZE_Y}; the touch pointer rides its own channel
 *       and weights gaze down while it is active). A small idle
 *       jitter keeps the eyes alive at rest.</li>
 *   <li><b>Span constraint</b> runs last, on the placed points:
 *       sampled points must stay inside the body outline at their
 *       own height, blended by how face-on the eye is (an eye
 *       turning away at the rim is allowed to hug the edge), and
 *       the centre is clamped vertically by the eye's own extent.
 *       An eye rotated behind the sphere is not drawn.</li>
 * </ol>
 *
 * <p>All coordinates are viewbox units (see {@link GrokBotData}).
 * The head turn and the gap / width / height / pulse constants are
 * Dost's calibrated mark form: they were fitted by measuring the
 * local control build cell by cell (see docs/EYE-AUDIT.zh-CN.md),
 * not transcribed from any reference table. The body itself stays
 * Dost's standard shapes; {@code bodyScale} maps native eye
 * coordinates onto the drawn body size so eye proportions relative
 * to the body match the control build.
 */
final class EyeGeometry {
    private EyeGeometry() {}

    /** Gaze full deflection, native units. */
    static final float GAZE_X = 15f;
    static final float GAZE_Y = 9f;
    /** Touch-pointer full deflection, native units. */
    static final float POINTER_X = 13.2f;
    static final float POINTER_Y = 8.4f;
    /** Extra eye scale at the middle of a morph (settles to 1). */
    static final float MORPH_PULSE = 0.07f;
    /** Centre-separation stretch of the turned face. */
    private static final float GAP = 1.18f;
    /** Eye width / height calibration. */
    private static final float EYE_WIDTH = 0.96f;
    private static final float EYE_HEIGHT = 0.92f;
    /**
     * Head turn as one relative rotation, axis-angle in degrees
     * (x, y, z components of the rotation vector, ~16.7 degrees
     * total). Fitted against the control build; see class doc.
     */
    private static final float[] HEAD_TURN_DEG = {12.612f, -10.055f, -4.395f};
    private static final float[] TURN = rotationFromVector(HEAD_TURN_DEG);

    /** Placed points plus per-eye visibility (behind the sphere). */
    static final class Result {
        final float[][][] points;
        final boolean[] visible;

        Result(float[][][] points, boolean[] visible) {
            this.points = points;
            this.visible = visible;
        }
    }

    /** Rotation matrix (row-major 3x3) from a rotation vector. */
    private static float[] rotationFromVector(float[] deg) {
        double x = Math.toRadians(deg[0]);
        double y = Math.toRadians(deg[1]);
        double z = Math.toRadians(deg[2]);
        double angle = Math.sqrt(x * x + y * y + z * z);
        if (angle < 1e-9) return new float[] {1, 0, 0, 0, 1, 0, 0, 0, 1};
        double ux = x / angle, uy = y / angle, uz = z / angle;
        double c = Math.cos(angle), s = Math.sin(angle), t = 1 - c;
        return new float[] {
            (float) (t * ux * ux + c), (float) (t * ux * uy - s * uz),
            (float) (t * ux * uz + s * uy),
            (float) (t * ux * uy + s * uz), (float) (t * uy * uy + c),
            (float) (t * uy * uz - s * ux),
            (float) (t * ux * uz - s * uy), (float) (t * uy * uz + s * ux),
            (float) (t * uz * uz + c),
        };
    }

    /** Morph pulse factor for a clamped morph parameter in [0, 1]. */
    static float pulse(float morphT) {
        float t = clamp(morphT, 0f, 1f);
        return 1f + MORPH_PULSE * (float) Math.sin(Math.PI * t);
    }

    /** out = from + (to - from) * t for both 48-point rings. */
    static void lerpRings(float[][][] from, float[][][] to, float t,
                          float[][][] out) {
        float k = clamp(t, 0f, 1f);
        for (int e = 0; e < 2; e++)
            for (int i = 0; i < 48; i++)
                for (int a = 0; a < 2; a++)
                    out[e][i][a] = from[e][i][a]
                            + (to[e][i][a] - from[e][i][a]) * k;
    }

    /**
     * Horizontal span [left, right] of a closed outline polygon at
     * height {@code y}. {@code centreX} splits left/right crossings;
     * a side with no crossing collapses to {@code centreX}.
     */
    static float[] spanAt(float[][] outline, float centreX, float y) {
        float left = Float.NEGATIVE_INFINITY;
        float right = Float.POSITIVE_INFINITY;
        for (int i = 0; i < outline.length; i++) {
            float[] a = outline[i];
            float[] b = outline[(i + 1) % outline.length];
            if ((a[1] <= y) == (b[1] <= y)) continue;
            float x = a[0] + (b[0] - a[0]) * (y - a[1]) / (b[1] - a[1]);
            if (x <= centreX) left = Math.max(left, x);
            else right = Math.min(right, x);
        }
        return new float[] {
            Float.isFinite(left) ? left : centreX,
            Float.isFinite(right) ? right : centreX,
        };
    }

    /**
     * Place both eye rings.
     *
     * @param rings morphed rings in native viewbox coordinates
     * @param faceCentre native face centre the data is authored around
     * @param faceScaleX shape face scale for centre offsets (x)
     * @param faceScaleY shape face scale for centre offsets (y)
     * @param eyeScaleProp shape eye-scale proportion
     * @param bodyScale drawn body size over native body size; placed
     *        points are scaled about the face centre by this factor
     * @param gazeX gaze deflection in native units (±{@link #GAZE_X})
     * @param gazeY gaze deflection in native units (±{@link #GAZE_Y})
     * @param pointerX touch-pointer offset (±{@link #POINTER_X})
     * @param pointerY touch-pointer offset (±{@link #POINTER_Y})
     * @param hasPointer pointer channel active (gaze weighted 0.2)
     * @param blink eyelid openness; 1 open, ~0.05 closed, &gt;1 overshoot
     * @param boost eye-scale boost (state emphasis, 1 at rest)
     * @param morphT morph parameter in [0, 1] (drives the pulse)
     * @param winkEye eye index winking, or -1
     * @param winkFrac wink progress in [0, 1] (320ms cycle)
     * @param jitter idle micro-motion on/off (off for static preview)
     * @param nowMs clock for the jitter
     * @param outline body outline polygon in drawing coordinates,
     *        for the span constraint
     */
    static Result place(float[][][] rings, float faceCentre,
                        float faceScaleX, float faceScaleY,
                        float eyeScaleProp, float bodyScale,
                        float gazeX, float gazeY,
                        float pointerX, float pointerY, boolean hasPointer,
                        float blink, float boost, float morphT,
                        int winkEye, float winkFrac,
                        boolean jitter, long nowMs,
                        float[][] outline) {
        float fc = faceCentre;
        float pulse = pulse(morphT);
        float fsx = faceScaleX * GAP;
        float fsy = faceScaleY;
        // Outline in native coordinates (inverse body scale), so the
        // span constraint works in the frame the eyes are placed in.
        float[][] nativeOutline = new float[outline.length][2];
        float top = Float.POSITIVE_INFINITY;
        float bottom = Float.NEGATIVE_INFINITY;
        for (int i = 0; i < outline.length; i++) {
            nativeOutline[i][0] = fc + (outline[i][0] - fc) / bodyScale;
            nativeOutline[i][1] = fc + (outline[i][1] - fc) / bodyScale;
            top = Math.min(top, nativeOutline[i][1]);
            bottom = Math.max(bottom, nativeOutline[i][1]);
        }

        float[][] cen = new float[2][2];
        float[] halfX = new float[2];
        for (int e = 0; e < 2; e++) {
            float sx = 0, sy = 0;
            for (int i = 0; i < 48; i++) {
                sx += rings[e][i][0];
                sy += rings[e][i][1];
            }
            cen[e][0] = sx / 48f;
            cen[e][1] = sy / 48f;
            for (int i = 0; i < 48; i++)
                halfX[e] = Math.max(halfX[e],
                        Math.abs(rings[e][i][0] - cen[e][0]));
        }
        // Inter-eye gap cap: the widest the eyes may scale before
        // their inner edges meet, from the face-scaled centre
        // distance and the native half extents.
        float centreDist = Math.abs(cen[1][0] - cen[0][0]) * fsx;
        float cap = halfX[0] + halfX[1] > 0.5f
                ? clamp(centreDist / (halfX[0] + halfX[1]), 0.35f, 4f)
                : 4f;
        float base = Math.min(clamp(boost, 0.2f, 2f)
                * clamp(eyeScaleProp, 0.25f, 4f), cap / pulse);
        float widthScale = Math.min(base * clamp(EYE_WIDTH, 0.2f, 3f),
                cap / pulse);
        float heightScale = base * clamp(EYE_HEIGHT, 0.2f, 3f);
        float[] cr = TURN;

        float[][][] out = new float[2][48][2];
        boolean[] visible = new boolean[2];
        for (int e = 0; e < 2; e++) {
            float gn = cen[e][0];
            float ti = cen[e][1];
            // Lid floor 0.10 (subjective, beyond the control build's
            // 0.04): at the default 56dp ball the fully closed line
            // would otherwise be ~0.4dp thick and vanish into
            // antialiasing; 0.10 keeps a visible closed-eye line.
            float lid = Math.max(blink, 0.10f);
            if (e == winkEye) {
                float fr = winkFrac < 0.42f
                        ? 1f - winkFrac / 0.42f
                        : (winkFrac - 0.42f) / 0.58f;
                // Smoothstep the wink profile (subjective): the raw
                // triangle has a velocity cusp at full closure.
                fr = clamp(fr, 0f, 1f);
                fr = fr * fr * (3f - 2f * fr);
                lid = Math.max(lid * fr, 0.10f);
            }
            // Eye centre on the unit sphere, rotated by the head turn.
            float xr = (gn - fc) / fc;
            float fr = (fc - ti) / fc;
            float ia = (float) Math.sqrt(Math.max(0f,
                    1f - xr * xr - fr * fr));
            if (ia == 0f) ia = 0.02f;
            float li = cr[0] * xr + cr[1] * fr + cr[2] * ia;
            float bl = cr[3] * xr + cr[4] * fr + cr[5] * ia;
            float io = cr[6] * xr + cr[7] * fr + cr[8] * ia;
            float wo = li * fc * fsx;
            float sre = clamp(fc - bl * fc * fsy, top + 2f, bottom - 2f);
            // Tangent frame at the centre, pushed through the turn:
            // the Jacobian of the projection, as a 2x2 affine.
            float uo = -fr * xr, tl = 1f - fr * fr, zi = -fr * ia;
            float yo = (float) Math.hypot(Math.hypot(uo, tl), zi);
            if (yo < 1e-6f) { uo = 0f; tl = 0f; zi = 1f; }
            else { uo /= yo; tl /= yo; zi /= yo; }
            float md = fr * zi - ia * tl;
            float oc = ia * uo - xr * zi;
            float yu = xr * tl - fr * uo;
            float vm = cr[0] * uo + cr[1] * tl + cr[2] * zi;
            float hme = cr[3] * uo + cr[4] * tl + cr[5] * zi;
            float nre = cr[0] * md + cr[1] * oc + cr[2] * yu;
            float ere = cr[3] * md + cr[4] * oc + cr[5] * yu;
            float cre = md, ha = -oc, ci = uo, ys = -tl;
            float ku = cre * ys - ci * ha;
            if (ku == 0f) ku = 1e-6f;
            float ql = ys / ku, gee = -ci / ku;
            float bm = -ha / ku, ire = cre / ku;
            float km = nre * ql + vm * bm;
            float fee = nre * gee + vm * ire;
            float ree = -ere * ql - hme * bm;
            float zee = -ere * gee - hme * ire;
            float cScale = Math.max((float) Math.hypot(km, ree), 0.02f);
            float vre = Math.max((float) Math.hypot(fee, zee), 0.02f);
            visible[e] = io > 0.02f;
            float tre = smoothstep(clamp(io / 0.5f, 0f, 1f));

            float kj = 0f, ko = 0f;
            if (jitter) {
                kj = (float) (Math.sin(nowMs * 42e-5 + e) * 1.4
                        + Math.sin(nowMs * 0.001 + e * 2) * 0.5);
                ko = (float) (Math.sin(nowMs * 58e-5 + e) * 0.9);
            }
            if (hasPointer) {
                kj += pointerX;
                ko += pointerY;
            }
            float gazeW = hasPointer ? 0.2f : 1f;
            kj += gazeX * gazeW;
            ko += gazeY * gazeW;

            float vee = clamp(cScale * widthScale * pulse, 0.02f, 2.4f);
            float scaleY = clamp(vre * lid * heightScale * pulse,
                    0.02f, 2.4f);
            float ume = 21f * scaleY + 2f;
            float vl = clamp(sre + ko * fsy, top + ume, bottom - ume);
            // Span constraint on sampled points at their own height,
            // no inset: rim expressions hug the silhouette, blended
            // by how face-on the eye is.
            float lo = Float.NEGATIVE_INFINITY;
            float hi = Float.POSITIVE_INFINITY;
            for (int i = 0; i < 48; i += 2) {
                float frp = (rings[e][i][0] - gn) * vee;
                float[] span = spanAt(nativeOutline, fc,
                        vl + (rings[e][i][1] - ti) * scaleY);
                lo = Math.max(lo, span[0] - frp);
                hi = Math.min(hi, span[1] - frp);
            }
            float xre = fc + wo + kj * fsx;
            float lx = lo <= hi ? clamp(xre, lo, hi) : (lo + hi) / 2f;
            float dd = lx + (xre - lx) * (1f - tre);

            float frM = clamp(widthScale * pulse, 0.02f, 2.4f);
            float iaM = clamp(lid * heightScale * pulse, 0.02f, 2.4f);
            float liM = km * frM, blM = ree * frM;
            float ioM = fee * iaM, uoM = zee * iaM;
            for (int i = 0; i < 48; i++) {
                float dx = rings[e][i][0] - gn;
                float dy = rings[e][i][1] - ti;
                float px = dd + liM * dx + ioM * dy;
                float py = vl + blM * dx + uoM * dy;
                out[e][i][0] = fc + (px - fc) * bodyScale;
                out[e][i][1] = fc + (py - fc) * bodyScale;
            }
        }
        return new Result(out, visible);
    }

    private static float smoothstep(float x) {
        return x * x * (3f - 2f * x);
    }

    private static float clamp(float v, float lo, float hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
