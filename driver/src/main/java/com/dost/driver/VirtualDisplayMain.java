package com.dost.driver;

import android.app.ActivityManager;
import android.app.ActivityOptions;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.system.Os;
import android.util.Base64;
import android.view.Display;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Privileged virtual-display probe process (M0).
 *
 * <p>Run by the app through Shizuku as {@code app_process} with this APK on the
 * classpath, so it executes with the Shizuku identity (shell, or root when
 * Shizuku itself runs as root) instead of the app uid. It owns one hidden
 * virtual display and speaks JSON lines on stdin/stdout: one request object
 * per line, one response object per line, request ids echoed. Diagnostics go
 * to stderr only, so stdout stays a clean protocol channel.
 *
 * <p>The display is the legacy kind: a public, own-content-only virtual
 * display rendered into an {@link ImageReader} surface. No presentation flag
 * (apps treat presentation displays as cast targets) and no system
 * decorations, so nothing appears on the physical screen. Frames are kept as
 * "latest frame wins" in a small holder; screenshots encode from it on
 * demand, and a future floating preview can poll the same holder at low fps
 * instead of needing a second capture path.
 *
 * <p>Hidden framework APIs (display manager constructor, activity/input/
 * window manager services, task display ids) are reached by reflection only;
 * this file compiles against the public SDK.
 */
public final class VirtualDisplayMain {
    private static final String DISPLAY_NAME = "dost-virtual";
    private static final String SHELL_PACKAGE = "com.android.shell";

    // VirtualDisplay flag bits. The first four are public DisplayManager
    // constants; the rest are hidden bits with stable values since Android 13.
    private static final int FLAG_SUPPORTS_TOUCH = 1 << 6;
    private static final int FLAG_DESTROY_CONTENT_ON_REMOVAL = 1 << 8;
    private static final int FLAG_TRUSTED = 1 << 10;
    private static final int FLAG_OWN_DISPLAY_GROUP = 1 << 11;
    private static final int FLAG_ALWAYS_UNLOCKED = 1 << 12;
    private static final int FLAG_TOUCH_FEEDBACK_DISABLED = 1 << 13;
    private static final int FLAG_OWN_FOCUS = 1 << 14;
    private static final int FLAG_DEVICE_DISPLAY_GROUP = 1 << 15;
    private static final int FLAG_STEAL_TOP_FOCUS_DISABLED = 1 << 16;

    // Display.getFlags() uses a different bit space from the request flags
    // above once the display exists.
    private static final int DISPLAY_FLAG_TRUSTED = 1 << 7;
    private static final int DISPLAY_FLAG_OWN_DISPLAY_GROUP = 1 << 8;
    private static final int DISPLAY_FLAG_ALWAYS_UNLOCKED = 1 << 9;
    private static final int DISPLAY_FLAG_TOUCH_FEEDBACK_DISABLED = 1 << 10;
    private static final int DISPLAY_FLAG_OWN_FOCUS = 1 << 11;
    private static final int DISPLAY_FLAG_STEAL_TOP_FOCUS_DISABLED = 1 << 12;

    private static final int INJECT_ASYNC = 0;
    private static final int INJECT_WAIT_FOR_FINISH = 2;

    private VirtualDisplayMain() {
    }

    public static void main(String[] args) {
        // ActivityThread.systemMain() creates a Handler and requires a Looper
        // on this thread; without it, it throws "Can't create handler...".
        if (Looper.myLooper() == null) Looper.prepareMainLooper();
        Probe probe = new Probe();
        BufferedReader in = new BufferedReader(
                new InputStreamReader(System.in, StandardCharsets.UTF_8));
        PrintWriter out = new PrintWriter(System.out, true);
        log("probe started uid=" + Process.myUid() + " euid=" + euid()
                + " sdk=" + Build.VERSION.SDK_INT);
        try {
            String line;
            while ((line = in.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty()) continue;
                JSONObject request;
                try {
                    request = new JSONObject(line);
                } catch (Exception e) {
                    out.println(errorJson(-1, "bad_request", "request is not a JSON object"));
                    continue;
                }
                long id = request.optLong("id", -1);
                String cmd = request.optString("cmd", "");
                try {
                    JSONObject result = probe.handle(cmd, request);
                    JSONObject response = new JSONObject();
                    response.put("id", id);
                    response.put("ok", true);
                    response.put("result", result);
                    out.println(response.toString());
                } catch (ProbeException e) {
                    out.println(errorJson(id, e.code, e.getMessage(), e.outcome));
                } catch (Throwable t) {
                    log("command " + cmd + " failed: " + t);
                    out.println(errorJson(id, "internal_error", String.valueOf(t), null));
                }
                out.flush();
                if ("quit".equals(cmd)) break;
            }
        } catch (Exception e) {
            log("stdin loop ended: " + e);
        } finally {
            probe.shutdown();
            log("probe exiting");
        }
        System.exit(0);
    }

    private static String errorJson(long id, String code, String message) {
        return errorJson(id, code, message, null);
    }

    private static String errorJson(long id, String code, String message, String outcome) {
        try {
            JSONObject o = new JSONObject();
            o.put("id", id);
            o.put("ok", false);
            o.put("error_code", code);
            o.put("error", message == null ? code : message);
            if (outcome != null) o.put("outcome", outcome);
            return o.toString();
        } catch (Exception e) {
            return "{\"id\":" + id + ",\"ok\":false,\"error_code\":\"internal_error\"}";
        }
    }

    private static void log(String message) {
        System.err.println("[vd-probe] " + message);
        System.err.flush();
    }

    private static int euid() {
        try {
            return Os.geteuid();
        } catch (Throwable t) {
            return -1;
        }
    }

    /** A probe failure with a stable error code for the app side to surface. */
    private static final class ProbeException extends Exception {
        final String code;
        /** "not_sent" when nothing reached the display, else null. */
        final String outcome;

        ProbeException(String code, String message) {
            this(code, message, null);
        }

        ProbeException(String code, String message, String outcome) {
            super(message);
            this.code = code;
            this.outcome = outcome;
        }
    }

    /** System context that reports the shell package, like other shell tools. */
    private static final class ShellContext extends ContextWrapper {
        ShellContext(Context base) {
            super(base);
        }

        @Override
        public String getPackageName() {
            return SHELL_PACKAGE;
        }

        @Override
        public String getOpPackageName() {
            return SHELL_PACKAGE;
        }
    }

    // ------------------------------------------------------------------ probe

    private static final class Probe {
        private Context context;
        private DisplayManager displayManager;
        private VirtualDisplay virtualDisplay;
        private ImageReader reader;
        private HandlerThread readerThread;

        private int displayId = -1;
        private int width;
        private int height;
        private int dpi;
        private int flagTier = -1;
        private String sizeSource = "logical";
        private int requestedFlags;
        private String lastError;

        // Latest-frame holder: the reader callback replaces the stored image
        // (closing the previous one) so screenshots and any future preview
        // poll always see a fresh frame instead of a stalled buffer queue.
        private final Object frameLock = new Object();
        private Image latestImage;
        private long latestFrameTimestampNs;
        private long frameCount;
        private String lastScreenshotHash;

        private final Map<String, Object> services = new LinkedHashMap<>();
        private Method setDisplayIdMethod;
        private boolean setDisplayIdStatic;
        private String setDisplayIdHow;

        JSONObject handle(String cmd, JSONObject req) throws Exception {
            switch (cmd) {
                case "ping":
                    return ping();
                case "start":
                    return start(req);
                case "status":
                    return status();
                case "resize":
                    return resize(req);
                case "launch":
                    return launch(req);
                case "screenshot":
                    return screenshot(req);
                case "tap":
                    return tap(req);
                case "swipe":
                    return swipe(req);
                case "key":
                    return key(req);
                case "visible_packages":
                    return visiblePackages();
                case "type":
                    return type(req);
                case "wait_change":
                    return waitChange(req);
                case "stop_display":
                    return stopDisplay();
                case "quit": {
                    JSONObject o = new JSONObject();
                    o.put("bye", true);
                    return o;
                }
                default:
                    throw new ProbeException("unknown_command", "Unknown command: " + cmd, "not_sent");
            }
        }

        void shutdown() {
            releaseDisplay();
        }

        private JSONObject ping() throws Exception {
            JSONObject o = new JSONObject();
            o.put("pong", true);
            o.put("pid", Process.myPid());
            o.put("uid", Process.myUid());
            o.put("euid", euid());
            o.put("sdk", Build.VERSION.SDK_INT);
            o.put("running", virtualDisplay != null);
            o.put("display_id", displayId);
            return o;
        }

        // ---------------------------------------------------------- lifecycle

        private synchronized JSONObject start(JSONObject req) throws Exception {
            int w = req.optInt("width", 0);
            int h = req.optInt("height", 0);
            int d = req.optInt("dpi", 0);
            if (w < 320 || w > 4096 || h < 320 || h > 4096 || d < 120 || d > 640) {
                throw new ProbeException("invalid_args",
                        "width/height must be 320-4096 and dpi 120-640", "not_sent");
            }
            if (virtualDisplay != null) {
                if (w == width && h == height && d == dpi) {
                    JSONObject o = status();
                    o.put("already_running", true);
                    return o;
                }
                // Resizing mid-session shifts every layout and breaks the
                // coordinates the agent is holding; stop first instead.
                throw new ProbeException("virtual_already_running",
                        "The virtual display is already running at " + width + "x" + height
                                + "@" + dpi + ". Call vdisplay_stop before starting "
                                + "it at " + w + "x" + h + "@" + d + ".",
                        "not_sent");
            }
            ensureContext();

            HandlerThread thread = new HandlerThread("dost-vd-reader");
            thread.start();
            ImageReader newReader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2);
            newReader.setOnImageAvailableListener(r -> {
                Image image;
                try {
                    image = r.acquireLatestImage();
                } catch (Throwable t) {
                    return;
                }
                if (image == null) return;
                synchronized (frameLock) {
                    if (latestImage != null) latestImage.close();
                    latestImage = image;
                    latestFrameTimestampNs = image.getTimestamp();
                    frameCount++;
                }
            }, new Handler(thread.getLooper()));

            int base = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC
                    | DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
                    | FLAG_SUPPORTS_TOUCH
                    | FLAG_DESTROY_CONTENT_ON_REMOVAL;
            List<Integer> tiers = flagTiers(base);
            VirtualDisplay created = null;
            int usedTier = -1;
            int usedFlags = 0;
            SecurityException lastRefusal = null;
            for (int i = 0; i < tiers.size(); i++) {
                int flags = tiers.get(i);
                try {
                    created = displayManager.createVirtualDisplay(
                            DISPLAY_NAME, w, h, d, newReader.getSurface(), flags);
                    usedTier = i;
                    usedFlags = flags;
                    break;
                } catch (SecurityException e) {
                    // The privileged identity may lack one of the trusted
                    // display permissions; the next tier asks for less.
                    lastRefusal = e;
                    log("createVirtualDisplay tier " + i + " refused: " + e.getMessage());
                }
            }
            if (created == null) {
                newReader.close();
                thread.quitSafely();
                lastError = lastRefusal == null ? "createVirtualDisplay returned null"
                        : String.valueOf(lastRefusal.getMessage());
                throw new ProbeException("virtual_display_refused",
                        "createVirtualDisplay was refused at every flag tier: " + lastError,
                        "not_sent");
            }

            readerThread = thread;
            reader = newReader;
            virtualDisplay = created;
            width = w;
            height = h;
            dpi = d;
            sizeSource = req.optString("size_source", "logical");
            flagTier = usedTier;
            requestedFlags = usedFlags;
            Display display = created.getDisplay();
            displayId = display == null ? -1 : display.getDisplayId();
            lastError = null;
            log("display created id=" + displayId + " " + w + "x" + h + "@" + d
                    + " tier=" + usedTier + " flags=0x" + Integer.toHexString(usedFlags));

            JSONObject o = status();
            o.put("already_running", false);
            o.put("rotation_frozen", freezeRotation());
            o.put("frame_available", waitForFrame(600));
            return o;
        }

        /** Flag sets to try, most capable first. */
        private List<Integer> flagTiers(int base) {
            List<Integer> tiers = new ArrayList<>();
            int sdk = Build.VERSION.SDK_INT;
            if (sdk >= 34) {
                tiers.add(base | FLAG_TRUSTED | FLAG_OWN_DISPLAY_GROUP | FLAG_ALWAYS_UNLOCKED
                        | FLAG_TOUCH_FEEDBACK_DISABLED | FLAG_OWN_FOCUS
                        | FLAG_DEVICE_DISPLAY_GROUP | FLAG_STEAL_TOP_FOCUS_DISABLED);
                tiers.add(base | FLAG_TOUCH_FEEDBACK_DISABLED);
            } else if (sdk >= 33) {
                tiers.add(base | FLAG_TRUSTED | FLAG_OWN_DISPLAY_GROUP | FLAG_ALWAYS_UNLOCKED
                        | FLAG_TOUCH_FEEDBACK_DISABLED);
                tiers.add(base | FLAG_TOUCH_FEEDBACK_DISABLED);
            } else {
                tiers.add(base);
            }
            return tiers;
        }

        /**
         * Resize the live display in place (orientation adaptation).
         * VirtualDisplay.resize keeps the same display id and tasks, so
         * apps keep their state and only relayout — unlike release +
         * recreate, which destroys content on removal. The ImageReader
         * is swapped for one at the new size and handed over via
         * setSurface before the old reader closes, so frames keep
         * flowing. On failure the old size/surface stay in force.
         */
        private synchronized JSONObject resize(JSONObject req) throws Exception {
            requireDisplay();
            int w = req.optInt("width", 0);
            int h = req.optInt("height", 0);
            int d = req.optInt("dpi", dpi);
            if (w < 320 || w > 4096 || h < 320 || h > 4096 || d < 120 || d > 640) {
                throw new ProbeException("invalid_args",
                        "width/height must be 320-4096 and dpi 120-640", "not_sent");
            }
            if (w == width && h == height && d == dpi) {
                JSONObject o = status();
                o.put("resized", false);
                return o;
            }
            ImageReader newReader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2);
            HandlerThread thread = readerThread;
            newReader.setOnImageAvailableListener(r -> {
                Image image;
                try {
                    image = r.acquireLatestImage();
                } catch (Throwable t) {
                    return;
                }
                if (image == null) return;
                synchronized (frameLock) {
                    if (latestImage != null) latestImage.close();
                    latestImage = image;
                    latestFrameTimestampNs = image.getTimestamp();
                    frameCount++;
                }
            }, thread == null ? null : new Handler(thread.getLooper()));
            try {
                virtualDisplay.resize(w, h, d);
                virtualDisplay.setSurface(newReader.getSurface());
            } catch (Throwable t) {
                newReader.close();
                throw new ProbeException("virtual_resize_failed",
                        "resize to " + w + "x" + h + " refused: " + t.getMessage(),
                        "not_sent");
            }
            ImageReader old = reader;
            reader = newReader;
            width = w;
            height = h;
            dpi = d;
            synchronized (frameLock) {
                if (latestImage != null) {
                    latestImage.close();
                    latestImage = null;
                }
                latestFrameTimestampNs = 0;
            }
            lastScreenshotHash = null;
            if (old != null) {
                try {
                    old.close();
                } catch (Throwable ignored) {
                }
            }
            log("display resized id=" + displayId + " " + w + "x" + h + "@" + d);
            JSONObject o = status();
            o.put("resized", true);
            o.put("frame_available", waitForFrame(800));
            return o;
        }

        private synchronized JSONObject stopDisplay() throws Exception {
            boolean wasRunning = virtualDisplay != null;
            int stoppedId = displayId;
            JSONArray wasVisible = new JSONArray();
            if (wasRunning) {
                try {
                    wasVisible = visiblePackages().optJSONArray("packages");
                    if (wasVisible == null) wasVisible = new JSONArray();
                } catch (Throwable ignored) {
                    // Best effort: stopping must not fail on the report.
                }
            }
            releaseDisplay();
            JSONObject o = new JSONObject();
            o.put("stopped", wasRunning);
            o.put("display_id", stoppedId);
            o.put("was_visible_packages", wasVisible);
            return o;
        }

        private void releaseDisplay() {
            if (virtualDisplay != null) {
                try {
                    virtualDisplay.setSurface(null);
                } catch (Throwable ignored) {
                }
                try {
                    virtualDisplay.release();
                } catch (Throwable ignored) {
                }
                virtualDisplay = null;
            }
            synchronized (frameLock) {
                if (latestImage != null) {
                    latestImage.close();
                    latestImage = null;
                }
                latestFrameTimestampNs = 0;
            }
            if (reader != null) {
                try {
                    reader.close();
                } catch (Throwable ignored) {
                }
                reader = null;
            }
            if (readerThread != null) {
                readerThread.quitSafely();
                readerThread = null;
            }
            displayId = -1;
            flagTier = -1;
            requestedFlags = 0;
            lastScreenshotHash = null;
        }

        private JSONObject status() throws Exception {
            JSONObject o = new JSONObject();
            o.put("running", virtualDisplay != null);
            o.put("display_id", displayId);
            o.put("uid", Process.myUid());
            o.put("euid", euid());
            o.put("sdk", Build.VERSION.SDK_INT);
            o.put("pid", Process.myPid());
            if (virtualDisplay != null) {
                Display display = virtualDisplay.getDisplay();
                o.put("width", width);
                o.put("height", height);
                o.put("dpi", dpi);
                o.put("size_source", sizeSource);
                o.put("flag_tier", flagTier);
                o.put("requested_flags", requestedFlags);
                o.put("requested_flags_hex", "0x" + Integer.toHexString(requestedFlags));
                int effective = display == null ? 0 : display.getFlags();
                o.put("effective_flags", effective);
                o.put("effective_flags_hex", "0x" + Integer.toHexString(effective));
                o.put("display_group_id", displayGroupId(displayId));
                o.put("has_own_focus", (effective & DISPLAY_FLAG_OWN_FOCUS) != 0);
                o.put("effective_flags_decoded", decodeDisplayFlags(effective));
                o.put("display_state", display == null ? -1 : display.getState());
                o.put("rotation", display == null ? -1 : display.getRotation());
                o.put("orientation", width > height ? "landscape" : "portrait");
            }
            synchronized (frameLock) {
                o.put("frame_count", frameCount);
                if (latestFrameTimestampNs > 0) {
                    o.put("last_frame_age_ms", frameAgeMs(latestFrameTimestampNs));
                    o.put("last_frame_timestamp_ns", latestFrameTimestampNs);
                }
            }
            if (lastError != null) o.put("last_error", lastError);
            return o;
        }

        private JSONArray decodeDisplayFlags(int flags) {
            JSONArray names = new JSONArray();
            if ((flags & DISPLAY_FLAG_TRUSTED) != 0) names.put("TRUSTED");
            if ((flags & DISPLAY_FLAG_OWN_DISPLAY_GROUP) != 0) names.put("OWN_DISPLAY_GROUP");
            if ((flags & DISPLAY_FLAG_ALWAYS_UNLOCKED) != 0) names.put("ALWAYS_UNLOCKED");
            if ((flags & DISPLAY_FLAG_TOUCH_FEEDBACK_DISABLED) != 0) {
                names.put("TOUCH_FEEDBACK_DISABLED");
            }
            if ((flags & DISPLAY_FLAG_OWN_FOCUS) != 0) names.put("OWN_FOCUS");
            if ((flags & DISPLAY_FLAG_STEAL_TOP_FOCUS_DISABLED) != 0) {
                names.put("STEAL_TOP_FOCUS_DISABLED");
            }
            return names;
        }

        private int displayRotation() {
            if (virtualDisplay == null) return -1;
            Display display = virtualDisplay.getDisplay();
            return display == null ? -1 : display.getRotation();
        }

        private boolean hasOwnFocus() {
            if (virtualDisplay == null) return false;
            Display display = virtualDisplay.getDisplay();
            return display != null && (display.getFlags() & DISPLAY_FLAG_OWN_FOCUS) != 0;
        }

        private void requireDisplay() throws ProbeException {
            if (virtualDisplay == null || displayId < 0) {
                throw new ProbeException("virtual_not_started",
                        "The virtual display is not running; call vdisplay_create first.",
                        "not_sent");
            }
        }

        private boolean waitForFrame(long timeoutMs) {
            long deadline = SystemClock.uptimeMillis() + timeoutMs;
            while (SystemClock.uptimeMillis() < deadline) {
                synchronized (frameLock) {
                    if (latestImage != null) return true;
                }
                SystemClock.sleep(25);
            }
            synchronized (frameLock) {
                return latestImage != null;
            }
        }

        private long frameAgeMs(long timestampNs) {
            // Image timestamps and System.nanoTime share the monotonic clock.
            return Math.max(0, (System.nanoTime() - timestampNs) / 1_000_000L);
        }

        // --------------------------------------------------------- screenshot

        private JSONObject screenshot(JSONObject req) throws Exception {
            requireDisplay();
            int maxWidth = Math.max(240, Math.min(req.optInt("max_width", 540), 1440));
            int quality = Math.max(30, Math.min(req.optInt("quality", 75), 95));
            if (!waitForFrame(2000)) {
                throw new ProbeException("no_frame",
                        "The virtual display produced no frame yet.", "not_sent");
            }
            Bitmap bitmap;
            long timestampNs;
            long count;
            synchronized (frameLock) {
                if (latestImage == null) {
                    throw new ProbeException("no_frame",
                            "The virtual display produced no frame yet.", "not_sent");
                }
                bitmap = imageToBitmap(latestImage);
                timestampNs = latestFrameTimestampNs;
                count = frameCount;
            }
            try {
                boolean allBlack = isAllBlack(bitmap);
                String frameHash = frameHash(bitmap);
                boolean changed = !frameHash.equals(lastScreenshotHash);
                lastScreenshotHash = frameHash;
                Bitmap scaled = bitmap;
                if (bitmap.getWidth() > maxWidth) {
                    int scaledH = Math.max(1,
                            (int) Math.round((double) bitmap.getHeight() * maxWidth / bitmap.getWidth()));
                    scaled = Bitmap.createScaledBitmap(bitmap, maxWidth, scaledH, true);
                }
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                scaled.compress(Bitmap.CompressFormat.JPEG, quality, baos);
                JSONObject o = new JSONObject();
                o.put("mime_type", "image/jpeg");
                o.put("base64", Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP));
                o.put("width", width);
                o.put("height", height);
                o.put("screen_width", width);
                o.put("screen_height", height);
                o.put("image_width", scaled.getWidth());
                o.put("image_height", scaled.getHeight());
                o.put("display_id", displayId);
                o.put("flag_tier", flagTier);
                o.put("display_group_id", displayGroupId(displayId));
                o.put("has_own_focus", hasOwnFocus());
                o.put("rotation", displayRotation());
                o.put("frame_age_ms", frameAgeMs(timestampNs));
                o.put("frame_timestamp_ns", timestampNs);
                o.put("frame_count", count);
                o.put("all_black", allBlack);
                o.put("is_black", allBlack);
                o.put("frame_hash", frameHash);
                o.put("changed_since_last_screenshot", changed);
                if (scaled != bitmap) scaled.recycle();
                return o;
            } finally {
                bitmap.recycle();
            }
        }

        private Bitmap imageToBitmap(Image image) throws ProbeException {
            Image.Plane plane = image.getPlanes()[0];
            ByteBuffer buffer = plane.getBuffer();
            int pixelStride = plane.getPixelStride();
            int rowStride = plane.getRowStride();
            int rowPadding = rowStride - pixelStride * width;
            int paddedWidth = width + (pixelStride == 0 ? 0 : rowPadding / pixelStride);
            Bitmap padded = Bitmap.createBitmap(paddedWidth, height, Bitmap.Config.ARGB_8888);
            buffer.rewind();
            padded.copyPixelsFromBuffer(buffer);
            if (paddedWidth == width) return padded;
            Bitmap cropped = Bitmap.createBitmap(padded, 0, 0, width, height);
            padded.recycle();
            return cropped;
        }

        /**
         * Cheap sampled hash of the frame, so the agent can tell an
         * unchanged screen from a new one without re-reading the image.
         * Sampling a grid keeps it O(1) in display size; collisions only
         * cost a redundant screenshot read, never a wrong action.
         */
        private String frameHash(Bitmap bitmap) {
            long hash = 0xcbf29ce484222325L;
            int stepX = Math.max(1, bitmap.getWidth() / 48);
            int stepY = Math.max(1, bitmap.getHeight() / 48);
            for (int y = 0; y < bitmap.getHeight(); y += stepY) {
                for (int x = 0; x < bitmap.getWidth(); x += stepX) {
                    hash ^= bitmap.getPixel(x, y) & 0x00FFFFFFL;
                    hash *= 0x100000001b3L;
                }
            }
            return String.format("%016x", hash);
        }

        private boolean isAllBlack(Bitmap bitmap) {
            int stepX = Math.max(1, bitmap.getWidth() / 32);
            int stepY = Math.max(1, bitmap.getHeight() / 32);
            for (int y = 0; y < bitmap.getHeight(); y += stepY) {
                for (int x = 0; x < bitmap.getWidth(); x += stepX) {
                    if ((bitmap.getPixel(x, y) & 0x00FFFFFF) != 0) return false;
                }
            }
            return true;
        }

        // ------------------------------------------------------------- launch

        private JSONObject launch(JSONObject req) throws Exception {
            requireDisplay();
            String componentName = req.optString("component", "");
            String pkg = req.optString("package", "");
            ComponentName component = ComponentName.unflattenFromString(componentName);
            if (component == null) {
                throw new ProbeException("invalid_args",
                        "component must be a flattened component name", "not_sent");
            }
            if (pkg.isEmpty()) pkg = component.getPackageName();

            Intent intent = new Intent(Intent.ACTION_MAIN);
            intent.addCategory(Intent.CATEGORY_LAUNCHER);
            intent.setComponent(component);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                    | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                    | Intent.FLAG_ACTIVITY_MULTIPLE_TASK);

            JSONObject o = new JSONObject();
            o.put("package", pkg);
            o.put("component", componentName);
            o.put("display_id", displayId);

            String method = "activity_manager";
            int startCode = Integer.MIN_VALUE;
            String startError = null;
            try {
                startCode = startActivityReflective(intent);
            } catch (Throwable t) {
                startError = String.valueOf(unwrap(t));
            }
            if (startCode < 0) {
                method = "am_command";
                JSONObject am = runAmStart(intent);
                o.put("am_exit_code", am.optInt("exit_code", -1));
                String amOut = am.optString("output", "");
                if (!amOut.isEmpty()) o.put("am_output", amOut);
                // am can print its failure and still exit 0.
                if (am.optInt("exit_code", -1) != 0 || amReportedFailure(amOut)) {
                    o.put("launched_on_display", false);
                    o.put("method", method);
                    if (startError != null) o.put("activity_manager_error", startError);
                    return o;
                }
            }
            o.put("method", method);
            if (startCode != Integer.MIN_VALUE) o.put("start_code", startCode);
            if (startError != null) o.put("activity_manager_error", startError);

            TaskSnap task = pollTask(pkg, 4000);
            if (task == null) {
                o.put("launched_on_display", false);
                o.put("task_found", false);
                return o;
            }
            o.put("task_found", true);
            o.put("task_id", task.taskId);
            o.put("task_display_id", task.displayId);
            if (task.displayId == displayId) {
                o.put("launched_on_display", true);
                return o;
            }
            // The task landed somewhere else (an existing task can pull the
            // launch back to the main display). Try once to move it over.
            o.put("drifted_to", task.displayId);
            o.put("repin_attempted", true);
            String repinMethod = repinTask(task.taskId, pkg, intent);
            o.put("repin_method", repinMethod);
            TaskSnap after = pollTask(pkg, 2000);
            if (after != null) {
                o.put("task_id", after.taskId);
                o.put("task_display_id", after.displayId);
                o.put("launched_on_display", after.displayId == displayId);
            } else {
                o.put("launched_on_display", false);
            }
            return o;
        }

        private int startActivityReflective(Intent intent) throws Exception {
            Object am = service("activity", "android.app.IActivityManager");
            ActivityOptions options = ActivityOptions.makeBasic();
            options.setLaunchDisplayId(displayId);
            try {
                Method windowing = ActivityOptions.class
                        .getMethod("setLaunchWindowingMode", int.class);
                windowing.invoke(options, 1); // WINDOWING_MODE_FULLSCREEN
            } catch (Throwable ignored) {
                // Optional; the display id is the part that matters.
            }
            Bundle bundle = options.toBundle();

            List<Method> candidates = new ArrayList<>();
            for (Method m : am.getClass().getMethods()) {
                // startActivityAsUser is the shape shell tools use; plain
                // startActivity overloads are the fallback.
                if (m.getName().equals("startActivityAsUser")) candidates.add(0, m);
            }
            for (Method m : am.getClass().getMethods()) {
                if (m.getName().equals("startActivity")) candidates.add(m);
            }
            candidates.subList(Math.min(1, candidates.size()), candidates.size())
                    .sort((a, b) -> Integer.compare(
                            b.getParameterTypes().length, a.getParameterTypes().length));
            Throwable lastFailure = null;
            for (Method m : candidates) {
                Object[] argv = buildStartArgs(m.getParameterTypes(), intent, bundle);
                if (argv == null) continue;
                try {
                    Object ret = m.invoke(am, argv);
                    return ret instanceof Integer ? (Integer) ret : 0;
                } catch (InvocationTargetException e) {
                    lastFailure = e.getCause();
                    log("startActivity overload with " + argv.length
                            + " args failed: " + lastFailure);
                }
            }
            if (lastFailure instanceof Exception) throw (Exception) lastFailure;
            throw new IllegalStateException("no usable IActivityManager.startActivity overload");
        }

        /**
         * Fills a startActivity overload by parameter type. The known shapes
         * are (caller, callingPackage, intent, resolvedType, resultTo,
         * resultWho, requestCode, flags, profilerInfo, options[, userId]);
         * strings before the intent are the calling package, strings after it
         * stay null, ints are all zero (request code, flags, user 0).
         */
        private Object[] buildStartArgs(Class<?>[] types, Intent intent, Bundle bundle) {
            Object[] argv = new Object[types.length];
            boolean seenIntent = false;
            for (int i = 0; i < types.length; i++) {
                Class<?> type = types[i];
                if (type == Intent.class) {
                    argv[i] = intent;
                    seenIntent = true;
                } else if (type == Bundle.class) {
                    argv[i] = bundle;
                } else if (type == String.class) {
                    argv[i] = seenIntent ? null : SHELL_PACKAGE;
                } else if (type == int.class) {
                    argv[i] = 0;
                } else if (type == boolean.class) {
                    argv[i] = false;
                } else {
                    argv[i] = null;
                }
            }
            return seenIntent ? argv : null;
        }

        private JSONObject runAmStart(Intent intent) {
            return runCommand(new String[] {
                    "am", "start", "--display", String.valueOf(displayId),
                    intent.toUri(Intent.URI_INTENT_SCHEME)});
        }

        private boolean amReportedFailure(String output) {
            String lower = output.toLowerCase();
            return lower.contains("error:") || lower.contains("exception")
                    || lower.contains("does not exist")
                    || lower.contains("unable to resolve")
                    || lower.contains("permission denial");
        }

        /**
         * Moves a drifted task onto the virtual display, best route first:
         * moveRootTaskToDisplay (API 31+), moveStackToDisplay (29/30), the
         * am command, and finally relaunching the launch intent onto the
         * display. Each route is verified before trying the next.
         */
        private String repinTask(int taskId, String pkg, Intent intent) {
            try {
                Object atm = service("activity_task", "android.app.IActivityTaskManager");
                for (String name : new String[] {"moveRootTaskToDisplay", "moveStackToDisplay"}) {
                    for (Method m : atm.getClass().getMethods()) {
                        if (m.getName().equals(name) && m.getParameterTypes().length == 2) {
                            try {
                                m.invoke(atm, taskId, displayId);
                            } catch (Throwable t) {
                                log(name + " failed: " + unwrap(t));
                                continue;
                            }
                            if (taskOnDisplay(pkg)) return name;
                        }
                    }
                }
            } catch (Throwable t) {
                log("repin via activity task manager failed: " + unwrap(t));
            }
            JSONObject am = runCommand(new String[] {
                    "am", "display", "move-stack",
                    String.valueOf(taskId), String.valueOf(displayId)});
            if (am.optInt("exit_code", -1) == 0
                    && !amReportedFailure(am.optString("output", ""))
                    && taskOnDisplay(pkg)) {
                return "am_display_move_stack";
            }
            try {
                int code = startActivityReflective(intent);
                return "relaunch(start_code=" + code + ")";
            } catch (Throwable t) {
                log("repin relaunch failed: " + unwrap(t));
                return "relaunch_failed";
            }
        }

        private boolean taskOnDisplay(String pkg) {
            TaskSnap task = pollTask(pkg, 800);
            return task != null && task.displayId == displayId;
        }

        private JSONObject runCommand(String[] argv) {
            JSONObject o = new JSONObject();
            try {
                java.lang.Process process = Runtime.getRuntime().exec(argv);
                String output = readAll(process.getInputStream());
                String error = readAll(process.getErrorStream());
                int exit = process.waitFor();
                o.put("exit_code", exit);
                String combined = (output + error).trim();
                if (combined.length() > 512) combined = combined.substring(0, 512);
                o.put("output", combined);
            } catch (Exception e) {
                try {
                    o.put("exit_code", -1);
                    o.put("output", String.valueOf(e));
                } catch (Exception ignored) {
                }
            }
            return o;
        }

        private String readAll(InputStream in) {
            try {
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) > 0) baos.write(buf, 0, n);
                return new String(baos.toByteArray(), StandardCharsets.UTF_8);
            } catch (Exception e) {
                return "";
            }
        }

        // -------------------------------------------------------------- tasks

        private static final class TaskSnap {
            int taskId = -1;
            int displayId = -1;
            String pkg = "";
            boolean visible = true;
        }

        private TaskSnap pollTask(String pkg, long timeoutMs) {
            long deadline = SystemClock.uptimeMillis() + timeoutMs;
            TaskSnap found = null;
            while (true) {
                for (TaskSnap task : runningTasks()) {
                    if (pkg.equals(task.pkg)) {
                        found = task;
                        break;
                    }
                }
                if (found != null && found.displayId == displayId) return found;
                if (SystemClock.uptimeMillis() >= deadline) return found;
                SystemClock.sleep(250);
            }
        }

        private JSONObject visiblePackages() throws Exception {
            requireDisplay();
            Set<String> packages = new LinkedHashSet<>();
            boolean anyTask = false;
            for (TaskSnap task : runningTasks()) {
                anyTask = true;
                if (task.displayId == displayId && task.visible && !task.pkg.isEmpty()) {
                    packages.add(task.pkg);
                }
            }
            JSONObject o = new JSONObject();
            o.put("display_id", displayId);
            o.put("packages", new JSONArray(packages));
            o.put("tasks_readable", anyTask);
            return o;
        }

        private List<TaskSnap> runningTasks() {
            List<?> raw = null;
            try {
                ensureContext();
                ActivityManager am = (ActivityManager)
                        context.getSystemService(Context.ACTIVITY_SERVICE);
                if (am != null) raw = am.getRunningTasks(100);
            } catch (Throwable t) {
                log("running tasks via context failed: " + t);
            }
            if (raw == null || raw.isEmpty()) {
                try {
                    Object am = service("activity", "android.app.IActivityManager");
                    for (Method m : am.getClass().getMethods()) {
                        if (!m.getName().equals("getTasks")
                                && !m.getName().equals("getRunningTasks")) {
                            continue;
                        }
                        Class<?>[] types = m.getParameterTypes();
                        Object[] argv = new Object[types.length];
                        boolean usable = true;
                        for (int i = 0; i < types.length; i++) {
                            if (types[i] == int.class) argv[i] = 100;
                            else if (types[i] == boolean.class) argv[i] = false;
                            else usable = false;
                        }
                        if (!usable) continue;
                        Object ret = m.invoke(am, argv);
                        if (ret instanceof List && !((List<?>) ret).isEmpty()) {
                            raw = (List<?>) ret;
                            break;
                        }
                    }
                } catch (Throwable t) {
                    log("running tasks via activity manager failed: " + unwrap(t));
                }
            }
            List<TaskSnap> out = new ArrayList<>();
            if (raw == null) return out;
            for (Object info : raw) {
                TaskSnap snap = new TaskSnap();
                snap.taskId = intField(info, "taskId", intField(info, "id", -1));
                // displayId is a hidden field on RunningTaskInfo.
                snap.displayId = intField(info, "displayId", -1);
                snap.visible = taskVisible(info);
                ComponentName top = componentField(info, "topActivity");
                if (top == null) top = componentField(info, "baseActivity");
                if (top != null) snap.pkg = top.getPackageName();
                out.add(snap);
            }
            return out;
        }

        private boolean taskVisible(Object info) {
            try {
                Object value = info.getClass().getMethod("isVisible").invoke(info);
                if (value instanceof Boolean) return (Boolean) value;
            } catch (Throwable ignored) {
                // Older builds expose it as a field, or not at all.
            }
            return booleanField(info, "isVisible", true);
        }

        private Object fieldValue(Object target, String name) {
            Class<?> type = target.getClass();
            while (type != null) {
                try {
                    Field field = type.getDeclaredField(name);
                    field.setAccessible(true);
                    return field.get(target);
                } catch (NoSuchFieldException e) {
                    type = type.getSuperclass();
                } catch (Throwable t) {
                    return null;
                }
            }
            return null;
        }

        private int intField(Object target, String name, int fallback) {
            Object value = fieldValue(target, name);
            return value instanceof Integer ? (Integer) value : fallback;
        }

        private boolean booleanField(Object target, String name, boolean fallback) {
            Object value = fieldValue(target, name);
            return value instanceof Boolean ? (Boolean) value : fallback;
        }

        private ComponentName componentField(Object target, String name) {
            Object value = fieldValue(target, name);
            return value instanceof ComponentName ? (ComponentName) value : null;
        }

        // -------------------------------------------------------------- input

        private JSONObject tap(JSONObject req) throws Exception {
            requireDisplay();
            int x = req.optInt("x", -1);
            int y = req.optInt("y", -1);
            checkPoint(x, y);
            long downTime = SystemClock.uptimeMillis();
            boolean down = inject(motion(MotionEvent.ACTION_DOWN, downTime, downTime, x, y),
                    INJECT_WAIT_FOR_FINISH);
            SystemClock.sleep(60);
            boolean up = inject(motion(MotionEvent.ACTION_UP, downTime,
                    SystemClock.uptimeMillis(), x, y), INJECT_ASYNC);
            JSONObject o = inputResult();
            o.put("x", x);
            o.put("y", y);
            o.put("inject_down", down);
            o.put("inject_up", up);
            return o;
        }

        private JSONObject swipe(JSONObject req) throws Exception {
            requireDisplay();
            int x1 = req.optInt("x1", -1);
            int y1 = req.optInt("y1", -1);
            int x2 = req.optInt("x2", -1);
            int y2 = req.optInt("y2", -1);
            checkPoint(x1, y1);
            checkPoint(x2, y2);
            long duration = Math.max(50, Math.min(req.optLong("duration_ms", 300), 3000));
            long downTime = SystemClock.uptimeMillis();
            boolean down = inject(motion(MotionEvent.ACTION_DOWN, downTime, downTime, x1, y1),
                    INJECT_WAIT_FOR_FINISH);
            int steps = Math.max(2, (int) (duration / 16));
            boolean moves = true;
            for (int i = 1; i < steps; i++) {
                float fraction = (float) i / steps;
                int x = Math.round(x1 + (x2 - x1) * fraction);
                int y = Math.round(y1 + (y2 - y1) * fraction);
                SystemClock.sleep(duration / steps);
                moves &= inject(motion(MotionEvent.ACTION_MOVE, downTime,
                        SystemClock.uptimeMillis(), x, y), INJECT_ASYNC);
            }
            SystemClock.sleep(duration / steps);
            boolean up = inject(motion(MotionEvent.ACTION_UP, downTime,
                    SystemClock.uptimeMillis(), x2, y2), INJECT_ASYNC);
            JSONObject o = inputResult();
            o.put("inject_down", down);
            o.put("inject_moves", moves);
            o.put("inject_up", up);
            o.put("duration_ms", duration);
            return o;
        }

        private JSONObject key(JSONObject req) throws Exception {
            requireDisplay();
            int keycode = req.optInt("keycode", -1);
            if (keycode < 0) {
                throw new ProbeException("invalid_args", "keycode is required", "not_sent");
            }
            // Key events without their own focus route to whichever display
            // is focused, which would type into the user's main screen.
            if (!hasOwnFocus()) {
                throw new ProbeException("no_own_focus",
                        "The virtual display has no own focus (flag tier " + flagTier
                                + "), so key events would land on the main screen. Refused.",
                        "not_sent");
            }
            long now = SystemClock.uptimeMillis();
            boolean down = inject(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keycode, 0),
                    INJECT_WAIT_FOR_FINISH);
            boolean up = inject(new KeyEvent(now, SystemClock.uptimeMillis(),
                    KeyEvent.ACTION_UP, keycode, 0), INJECT_ASYNC);
            JSONObject o = inputResult();
            o.put("keycode", keycode);
            o.put("inject_down", down);
            o.put("inject_up", up);
            return o;
        }

        /**
         * Types text into the focused field on the virtual display via the
         * shared clipboard + KEYCODE_PASTE, which carries any Unicode. The
         * user's previous clipboard is saved and restored around the paste.
         * Refused without own focus: the paste key would land on the main
         * screen instead.
         */
        private JSONObject type(JSONObject req) throws Exception {
            requireDisplay();
            String text = req.optString("text", "");
            if (text.isEmpty()) {
                throw new ProbeException("invalid_args", "text is required", "not_sent");
            }
            if (!hasOwnFocus()) {
                throw new ProbeException("no_own_focus",
                        "The virtual display has no own focus (flag tier " + flagTier
                                + "), so pasted text would land on the main screen. Refused.",
                        "not_sent");
            }
            ensureContext();
            ClipboardManager cm = (ClipboardManager)
                    context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) {
                throw new ProbeException("clipboard_unavailable",
                        "No clipboard service in the probe process.", "not_sent");
            }
            ClipData previous = null;
            try {
                previous = cm.getPrimaryClip();
            } catch (Throwable ignored) {
                // A refused read-back only loses the restore, not the paste.
            }
            try {
                cm.setPrimaryClip(ClipData.newPlainText("dost", text));
            } catch (Throwable t) {
                throw new ProbeException("clipboard_unavailable",
                        "Clipboard write was refused: " + t.getMessage(), "not_sent");
            }
            boolean down;
            boolean up;
            try {
                long now = SystemClock.uptimeMillis();
                down = inject(new KeyEvent(now, now, KeyEvent.ACTION_DOWN,
                        KeyEvent.KEYCODE_PASTE, 0), INJECT_WAIT_FOR_FINISH);
                up = inject(new KeyEvent(now, SystemClock.uptimeMillis(),
                        KeyEvent.ACTION_UP, KeyEvent.KEYCODE_PASTE, 0), INJECT_ASYNC);
                // Give the target app a moment to read the clip before the
                // user's clipboard goes back.
                SystemClock.sleep(500);
            } finally {
                try {
                    if (previous != null) cm.setPrimaryClip(previous);
                    else cm.clearPrimaryClip();
                } catch (Throwable ignored) {
                }
            }
            JSONObject o = inputResult();
            o.put("method", "clipboard_paste");
            o.put("chars", text.length());
            o.put("inject_down", down);
            o.put("inject_up", up);
            o.put("clipboard_had_previous", previous != null);
            o.put("clipboard_restored", true);
            return o;
        }

        /**
         * Waits server-side until the frame hash differs from the baseline
         * (the current frame, or baseline_hash when given), so the agent
         * need not poll screenshots while an app loads. No image is sent.
         */
        private JSONObject waitChange(JSONObject req) throws Exception {
            requireDisplay();
            long timeoutMs = Math.max(0, Math.min(req.optLong("timeout_ms", 5000), 30000));
            if (!waitForFrame(2000)) {
                throw new ProbeException("no_frame",
                        "The virtual display produced no frame yet.", "not_sent");
            }
            String baseline = req.optString("baseline_hash", "");
            FrameSnap snap = frameSnap();
            if (baseline.isEmpty()) baseline = snap.hash;
            long started = SystemClock.uptimeMillis();
            long deadline = started + timeoutMs;
            boolean changed = !snap.hash.equals(baseline);
            while (!changed && SystemClock.uptimeMillis() < deadline) {
                SystemClock.sleep(100);
                FrameSnap next = frameSnap();
                if (next.count != snap.count) {
                    snap = next;
                    changed = !snap.hash.equals(baseline);
                }
            }
            JSONObject o = inputResult();
            o.put("changed", changed);
            o.put("elapsed_ms", SystemClock.uptimeMillis() - started);
            o.put("timeout_ms", timeoutMs);
            o.put("baseline_hash", baseline);
            o.put("frame_hash", snap.hash);
            o.put("frame_count", snap.count);
            o.put("frame_age_ms", frameAgeMs(snap.timestampNs));
            o.put("is_black", snap.black);
            return o;
        }

        private static final class FrameSnap {
            String hash;
            long count;
            long timestampNs;
            boolean black;
        }

        /** Hash/black/count of the latest frame, sampled from the image buffer. */
        private FrameSnap frameSnap() throws ProbeException {
            synchronized (frameLock) {
                if (latestImage == null) {
                    throw new ProbeException("no_frame",
                            "The virtual display produced no frame yet.", "not_sent");
                }
                FrameSnap snap = new FrameSnap();
                snap.count = frameCount;
                snap.timestampNs = latestFrameTimestampNs;
                Image.Plane plane = latestImage.getPlanes()[0];
                ByteBuffer buffer = plane.getBuffer();
                int pixelStride = plane.getPixelStride();
                int rowStride = plane.getRowStride();
                long hash = 0xcbf29ce484222325L;
                boolean black = true;
                int stepX = Math.max(1, width / 48);
                int stepY = Math.max(1, height / 48);
                for (int y = 0; y < height; y += stepY) {
                    for (int x = 0; x < width; x += stepX) {
                        int off = y * rowStride + x * pixelStride;
                        int rgb = ((buffer.get(off) & 0xFF) << 16)
                                | ((buffer.get(off + 1) & 0xFF) << 8)
                                | (buffer.get(off + 2) & 0xFF);
                        hash ^= rgb;
                        hash *= 0x100000001b3L;
                        if (rgb != 0) black = false;
                    }
                }
                snap.hash = String.format("%016x", hash);
                snap.black = black;
                return snap;
            }
        }

        private void checkPoint(int x, int y) throws ProbeException {
            if (x < 0 || y < 0 || x >= width || y >= height) {
                throw new ProbeException("invalid_args",
                        "point (" + x + "," + y + ") is outside the virtual display "
                                + width + "x" + height, "not_sent");
            }
        }

        private MotionEvent motion(int action, long downTime, long eventTime, int x, int y) {
            MotionEvent event = MotionEvent.obtain(downTime, eventTime, action, x, y, 0);
            event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            return event;
        }

        private JSONObject inputResult() throws Exception {
            JSONObject o = new JSONObject();
            o.put("display_id", displayId);
            o.put("has_own_focus", hasOwnFocus());
            o.put("rotation", displayRotation());
            if (setDisplayIdHow != null) o.put("display_id_method", setDisplayIdHow);
            return o;
        }

        private boolean inject(InputEvent event, int mode) throws Exception {
            try {
                if (!applyDisplayId(event)) {
                    throw new ProbeException("input_display_id_unavailable",
                            "No way to tag input events with display " + displayId
                                    + " on this Android build; refusing to inject untagged input.",
                            "not_sent");
                }
                // The context's InputManager carries the hidden
                // injectInputEvent; the raw IInputManager service is the
                // fallback if the context route is unavailable.
                Object target = null;
                try {
                    ensureContext();
                    target = context.getSystemService(Context.INPUT_SERVICE);
                } catch (Throwable t) {
                    log("input service from context failed: " + t);
                }
                if (target == null) {
                    target = service("input", "android.hardware.input.IInputManager");
                }
                Method inject = null;
                for (Method m : target.getClass().getMethods()) {
                    if (m.getName().equals("injectInputEvent")
                            && m.getParameterTypes().length == 2) {
                        inject = m;
                        break;
                    }
                }
                if (inject == null) {
                    throw new ProbeException("input_unavailable",
                            "injectInputEvent not found on " + target.getClass().getName(),
                            "not_sent");
                }
                inject.setAccessible(true);
                Object ret = inject.invoke(target, event, mode);
                return ret instanceof Boolean && (Boolean) ret;
            } finally {
                if (event instanceof MotionEvent) ((MotionEvent) event).recycle();
            }
        }

        /**
         * Tags an event with the virtual display id. The setter is hidden;
         * try the event's own method first, then the input manager's static
         * helper. The working route is cached and reported in results.
         */
        private boolean applyDisplayId(InputEvent event) {
            if (setDisplayIdMethod == null) {
                try {
                    setDisplayIdMethod = InputEvent.class.getMethod("setDisplayId", int.class);
                    setDisplayIdStatic = false;
                    setDisplayIdHow = "InputEvent.setDisplayId";
                } catch (Throwable ignored) {
                }
            }
            if (setDisplayIdMethod == null) {
                try {
                    Class<?> manager = Class.forName("android.hardware.input.InputManager");
                    setDisplayIdMethod = manager.getMethod(
                            "setDisplayId", InputEvent.class, int.class);
                    setDisplayIdStatic = true;
                    setDisplayIdHow = "InputManager.setDisplayId";
                } catch (Throwable ignored) {
                }
            }
            if (setDisplayIdMethod == null) {
                try {
                    Method m = InputEvent.class.getDeclaredMethod("setDisplayId", int.class);
                    m.setAccessible(true);
                    setDisplayIdMethod = m;
                    setDisplayIdStatic = false;
                    setDisplayIdHow = "InputEvent.setDisplayId(declared)";
                } catch (Throwable ignored) {
                }
            }
            if (setDisplayIdMethod == null) return false;
            try {
                if (setDisplayIdStatic) {
                    setDisplayIdMethod.invoke(null, event, displayId);
                } else {
                    setDisplayIdMethod.invoke(event, displayId);
                }
                try {
                    Object tagged = InputEvent.class.getMethod("getDisplayId").invoke(event);
                    return tagged instanceof Integer && (Integer) tagged == displayId;
                } catch (Throwable ignored) {
                    return true;
                }
            } catch (Throwable t) {
                log("setDisplayId via " + setDisplayIdHow + " failed: " + unwrap(t));
                setDisplayIdMethod = null;
                setDisplayIdHow = null;
                return false;
            }
        }

        // ------------------------------------------------- context & services

        private void ensureContext() throws Exception {
            if (context != null && displayManager != null) return;
            Class<?> threadClass = Class.forName("android.app.ActivityThread");
            Object thread = null;
            try {
                thread = threadClass.getMethod("systemMain").invoke(null);
            } catch (Throwable t) {
                log("ActivityThread.systemMain failed, trying currentActivityThread: "
                        + unwrap(t));
            }
            if (thread == null) {
                thread = threadClass.getMethod("currentActivityThread").invoke(null);
            }
            if (thread == null) {
                throw new ProbeException("no_system_context",
                        "Could not obtain an ActivityThread in the probe process", "not_sent");
            }
            Context system = (Context) threadClass.getMethod("getSystemContext").invoke(thread);
            context = new ShellContext(system);
            Constructor<DisplayManager> ctor =
                    DisplayManager.class.getDeclaredConstructor(Context.class);
            ctor.setAccessible(true);
            displayManager = ctor.newInstance(context);
        }

        /** A system service binder wrapped in its hidden AIDL interface. */
        private Object service(String name, String interfaceName) throws Exception {
            Object cached = services.get(name);
            if (cached != null) return cached;
            Class<?> serviceManager = Class.forName("android.os.ServiceManager");
            Object binder = serviceManager.getMethod("getService", String.class)
                    .invoke(null, name);
            if (binder == null) {
                throw new ProbeException("service_unavailable",
                        "System service " + name + " is not available", "not_sent");
            }
            Class<?> stub = Class.forName(interfaceName + "$Stub");
            Object service = stub.getMethod("asInterface", android.os.IBinder.class)
                    .invoke(null, binder);
            services.put(name, service);
            return service;
        }

        private int displayGroupId(int id) {
            if (id < 0) return -1;
            try {
                Class<?> globalClass = Class.forName("android.hardware.display.DisplayManagerGlobal");
                Object global = globalClass.getMethod("getInstance").invoke(null);
                Object info = globalClass.getMethod("getDisplayInfo", int.class)
                        .invoke(global, id);
                if (info == null) return -1;
                return intField(info, "displayGroupId", -1);
            } catch (Throwable t) {
                return -1;
            }
        }

        private boolean freezeRotation() {
            // A fresh virtual display should already be unrotated; only a
            // display the ROM rotated needs freezing, and a rotation that
            // stays non-zero is surfaced in status/screenshot meta because
            // injected coordinates would land transposed.
            if (displayRotation() == Surface.ROTATION_0) return true;
            try {
                Object wm = service("window", "android.view.IWindowManager");
                for (Method m : wm.getClass().getMethods()) {
                    if (!m.getName().equals("freezeDisplayRotation")) continue;
                    Class<?>[] types = m.getParameterTypes();
                    try {
                        if (types.length == 3) {
                            // Android 14 QPR3+/15: (displayId, rotation, callerPackage)
                            m.invoke(wm, displayId, Surface.ROTATION_0, SHELL_PACKAGE);
                            return displayRotation() == Surface.ROTATION_0;
                        }
                        if (types.length == 2) {
                            m.invoke(wm, displayId, Surface.ROTATION_0);
                            return displayRotation() == Surface.ROTATION_0;
                        }
                    } catch (Throwable t) {
                        log("freezeDisplayRotation/" + types.length + " failed: " + unwrap(t));
                    }
                }
            } catch (Throwable t) {
                log("freezeDisplayRotation failed: " + unwrap(t));
            }
            return false;
        }

        private static Throwable unwrap(Throwable t) {
            if (t instanceof InvocationTargetException
                    && ((InvocationTargetException) t).getCause() != null) {
                return ((InvocationTargetException) t).getCause();
            }
            return t;
        }
    }
}
