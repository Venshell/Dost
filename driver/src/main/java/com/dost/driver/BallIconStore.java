package com.dost.driver;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * Storage and priority for floating-ball images. One directory
 * (filesDir/ball/) holds both sources:
 *
 * <ol>
 *   <li>manual.* — the user's own pick from Settings/onboarding. Shown
 *       only while the manual flag is on; switching the source to
 *       agent/default flips the flag off but keeps the file, so
 *       switching back needs no re-pick. Removing deletes it.</li>
 *   <li>&lt;state&gt;.* — art the connected agent uploaded via
 *       dost_set_floating_icon (working/idle/default chain).</li>
 *   <li>neither — the built-in expression ball (colour + shape).</li>
 * </ol>
 *
 * The user's pick wins over agent art; that order is the UI contract
 * (自选图片 &gt; agent 提供 &gt; 默认表情球) and must not drift.
 * Files live in app-private storage, so they survive restarts and
 * overlay installs and never depend on a content-URI grant.
 */
final class BallIconStore {

    /** Same cap the agent upload path enforces. */
    static final int MAX_BYTES = 2 * 1024 * 1024;
    /** Bounds beyond this are rejected before any full decode. */
    static final int MAX_DIMENSION = 16384;
    static final String[] EXTENSIONS = {"gif", "webp", "png", "jpg"};

    private BallIconStore() {
    }

    static File dir(Context ctx) {
        return new File(ctx.getFilesDir(), FloatingUi.BALL_DIR);
    }

    /** Format by magic bytes; null when not PNG/JPEG/WebP/GIF. */
    static String sniffExtension(byte[] b) {
        if (b.length >= 8 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') {
            return "png";
        }
        if (b.length >= 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8) return "jpg";
        if (b.length >= 6 && b[0] == 'G' && b[1] == 'I' && b[2] == 'F') return "gif";
        if (b.length >= 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') {
            return "webp";
        }
        return null;
    }

    /** Only the exact names this store writes; no path tricks via prefs. */
    static boolean isManualName(String name) {
        if (name == null) return false;
        for (String ext : EXTENSIONS) {
            if (name.equals("manual." + ext)) return true;
        }
        return false;
    }

    /** The retained user pick, whether or not it is the active source. */
    static File customFile(Context ctx) {
        String name = Prefs.ballIconName(ctx);
        if (!isManualName(name)) return null;
        File f = new File(dir(ctx), name);
        return f.isFile() && f.length() > 0 ? f : null;
    }

    static boolean customActive(Context ctx) {
        return Prefs.ballIconManual(ctx) && customFile(ctx) != null;
    }

    static File agentFile(File dir, String state) {
        for (String ext : EXTENSIONS) {
            File f = new File(dir, state + "." + ext);
            if (f.isFile() && f.length() > 0) return f;
        }
        return null;
    }

    /** Agent art for previews: the resting look, not the working one. */
    static File agentPreviewFile(Context ctx) {
        return resolve(dir(ctx), false, "", "idle");
    }

    /** Publish only a fully written file. Serialize changes of format for a slot. */
    static synchronized void replaceIcon(File dir, String slot, String ext, byte[] bytes)
            throws IOException {
        File tmp = File.createTempFile("icon-", ".tmp", dir);
        try {
            try (FileOutputStream stream = new FileOutputStream(tmp)) {
                stream.write(bytes);
                stream.getFD().sync();
            }
            java.nio.file.Files.move(tmp.toPath(), new File(dir, slot + "." + ext).toPath(),
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            for (String old : EXTENSIONS) {
                if (!old.equals(ext)) new File(dir, slot + "." + old).delete();
            }
        } finally {
            tmp.delete();
        }
    }

    /**
     * The file the ball shows right now, or null for the built-in ball.
     * Pure file logic so the priority chain is unit-testable.
     */
    static File resolve(File dir, boolean manualOn, String manualName,
                        String state) {
        if (manualOn && isManualName(manualName)) {
            File manual = new File(dir, manualName);
            if (manual.isFile() && manual.length() > 0) return manual;
            // Missing/corrupt pick falls through to agent art, then default.
        }
        // Canonical-state chain: the live state's art first, then the
        // default fallback slot, then resting art. Surprised keeps
        // working art in the chain (the session is mid-action);
        // idle does not, so working-only art rests with the session.
        // States without a dedicated chain fall back the same way.
        String[] chain;
        switch (state == null ? "" : state) {
            case "working":
                chain = new String[] {"working", "default", "idle"};
                break;
            case "surprised":
                chain = new String[] {"surprised", "default", "working", "idle"};
                break;
            case "sleeping":
            case "powering-down":
                chain = new String[] {state, "default", "idle"};
                break;
            case "idle":
                chain = new String[] {"idle", "default"};
                break;
            default:
                chain = new String[] {state, "default", "idle"};
                break;
        }
        for (String s : chain) {
            File f = agentFile(dir, s);
            if (f != null) return f;
        }
        return null;
    }

    /**
     * Copies a picked image into app-private storage and makes it the
     * active source. Blocking IO; call off the main thread. Returns
     * false (leaving the previous pick untouched) for oversize,
     * unsupported, or undecodable input.
     */
    static boolean saveCustom(Context ctx, InputStream in) {
        try {
            byte[] bytes = readCapped(in, MAX_BYTES);
            if (bytes == null || bytes.length == 0) return false;
            String ext = sniffExtension(bytes);
            if (ext == null) return false;
            if (!boundsSane(bytes)) return false;
            if ("jpg".equals(ext)) {
                bytes = normalizeJpegOrientation(bytes);
            }
            File dir = dir(ctx);
            if (!dir.isDirectory() && !dir.mkdirs()) return false;
            String name = "manual." + ext;
            replaceIcon(dir, "manual", ext, bytes);
            Prefs.setBallIconName(ctx, name);
            Prefs.setBallIconManual(ctx, true);
            PhoneAccessibilityService.reloadFloatingIcon();
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Source switch: keep the file, just stop showing it (or resume). */
    static void setCustomActive(Context ctx, boolean active) {
        if (active && customFile(ctx) == null) return;
        Prefs.setBallIconManual(ctx, active);
        PhoneAccessibilityService.reloadFloatingIcon();
    }

    /** Removes the user pick entirely; agent art (if any) shows again. */
    static void clearCustom(Context ctx) {
        Prefs.setBallIconManual(ctx, false);
        Prefs.setBallIconName(ctx, "");
        File dir = dir(ctx);
        for (String ext : EXTENSIONS) {
            new File(dir, "manual." + ext).delete();
        }
        PhoneAccessibilityService.reloadFloatingIcon();
    }

    /** Reads at most {@code cap} bytes; null when the stream is longer. */
    static byte[] readCapped(InputStream in, int cap) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int n;
        while ((n = in.read(chunk)) > 0) {
            buf.write(chunk, 0, n);
            if (buf.size() > cap) return null;
        }
        return buf.toByteArray();
    }

    /** Header-only decode: rejects corrupt files and absurd dimensions. */
    static boolean boundsSane(byte[] bytes) {
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
        return opts.outWidth > 0 && opts.outHeight > 0
                && opts.outWidth <= MAX_DIMENSION && opts.outHeight <= MAX_DIMENSION;
    }

    /**
     * Album JPEGs often carry EXIF orientation instead of rotated
     * pixels; the ball would show them sideways. Bake the transform in
     * (downsampled — the ball is tiny) and re-encode. Any failure keeps
     * the original bytes.
     */
    private static byte[] normalizeJpegOrientation(byte[] bytes) {
        try {
            int orientation = new ExifInterface(new ByteArrayInputStream(bytes))
                    .getAttributeInt(ExifInterface.TAG_ORIENTATION,
                            ExifInterface.ORIENTATION_NORMAL);
            Matrix matrix = new Matrix();
            switch (orientation) {
                case ExifInterface.ORIENTATION_FLIP_HORIZONTAL:
                    matrix.postScale(-1, 1);
                    break;
                case ExifInterface.ORIENTATION_ROTATE_180:
                    matrix.postRotate(180);
                    break;
                case ExifInterface.ORIENTATION_FLIP_VERTICAL:
                    matrix.postScale(1, -1);
                    break;
                case ExifInterface.ORIENTATION_TRANSPOSE:
                    matrix.postRotate(90);
                    matrix.postScale(-1, 1);
                    break;
                case ExifInterface.ORIENTATION_ROTATE_90:
                    matrix.postRotate(90);
                    break;
                case ExifInterface.ORIENTATION_TRANSVERSE:
                    matrix.postRotate(270);
                    matrix.postScale(-1, 1);
                    break;
                case ExifInterface.ORIENTATION_ROTATE_270:
                    matrix.postRotate(270);
                    break;
                default:
                    return bytes;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
            opts.inJustDecodeBounds = false;
            opts.inSampleSize = sampleSize(opts.outWidth, opts.outHeight, 1024);
            Bitmap src = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
            if (src == null) return bytes;
            Bitmap rotated = Bitmap.createBitmap(
                    src, 0, 0, src.getWidth(), src.getHeight(), matrix, true);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            boolean ok = rotated.compress(Bitmap.CompressFormat.JPEG, 92, out);
            if (rotated != src) rotated.recycle();
            src.recycle();
            return ok && out.size() > 0 && out.size() <= MAX_BYTES
                    ? out.toByteArray() : bytes;
        } catch (Exception e) {
            return bytes;
        }
    }

    /** Power-of-two downsample keeping both sides >= target where possible. */
    static int sampleSize(int width, int height, int target) {
        int sample = 1;
        while (width / (sample * 2) >= target && height / (sample * 2) >= target) {
            sample *= 2;
        }
        return sample;
    }
}
