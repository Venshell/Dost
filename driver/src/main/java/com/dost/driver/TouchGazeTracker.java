package com.dost.driver;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/**
 * Real finger position for the ball's gaze, tier 2/3 only.
 *
 * <p>Android has no passive global-touch observer for apps: an
 * accessibility service that asks for touchscreen motion events
 * ({@code setMotionEventSources(SOURCE_TOUCHSCREEN)}) takes them away
 * from the rest of the system, and touch-exploration mode hijacks touch
 * semantics. Neither is acceptable for a cosmetic effect. What tier 2/3
 * already has is a shell/root identity, and the shell can read the
 * touchscreen's evdev node — {@code getevent} is a pure observer: it
 * never injects, grabs (no EVIOCGRAB) or delays input, so normal touch
 * is untouched. Coordinates are used in memory for the gaze direction
 * only: never logged, stored or sent anywhere.
 *
 * <p>The reader thread blocks on the event stream, so it costs nothing
 * while the finger is up; during a touch it parses a few short lines
 * per report and emits at most ~60 positions a second. The owner stops
 * the tracker when the ball is hidden, the screen is off, or a
 * sensitive app is in front (no sampling there at all).
 */
final class TouchGazeTracker {
    private static final String TAG = "Dost";

    interface Listener {
        /** Panel-normalized position (0..1) of the followed finger. */
        void onTouch(float nx, float ny);

        void onRelease();
    }

    private final Context ctx;
    private final Listener listener;
    private volatile boolean running;
    /** Last position actually emitted; 0 = stream never produced data. */
    private volatile long lastEmitAt;
    private volatile Process process;
    private volatile Thread thread;
    // Cache only within this tracker, across reader restarts.
    private volatile String cachedPath;
    private int cachedMaxX;
    private int cachedMaxY;

    TouchGazeTracker(Context ctx, Listener listener) {
        this.ctx = ctx.getApplicationContext();
        this.listener = listener;
    }

    boolean isRunning() {
        return running;
    }

    /**
     * True only while real finger positions are flowing. A live but
     * silent stream (wrong evdev node, buffering, permission) must not
     * suppress the accessibility fallback — that combination left the
     * gaze completely dead on device while looking "running".
     */
    boolean isEmitting() {
        return running && lastEmitAt > 0
                && SystemClock.uptimeMillis() - lastEmitAt < 2500;
    }

    /** Starts the reader if not already running. Safe to call repeatedly. */
    synchronized void start() {
        if (running) return;
        lastEmitAt = 0;
        running = true;
        thread = new Thread(this::run, "dost-touch-gaze");
        thread.setDaemon(true);
        thread.start();
    }

    synchronized void stop() {
        running = false;
        Process p = process;
        process = null;
        if (p != null) p.destroy();
        Thread t = thread;
        thread = null;
        if (t != null) t.interrupt();
    }

    private void run() {
        Process owned = null;
        try {
            if (cachedPath == null && !discover()) return;
            String path = cachedPath;
            if (thread != Thread.currentThread() || path == null
                    || !path.matches("/dev/input/event[0-9]+")) return;
            owned = ShizukuShell.newProcess(new String[] {
                    "sh", "-c", "exec /system/bin/getevent -lt " + path}, null);
            synchronized (this) {
                if (thread != Thread.currentThread()) return;
                process = owned;
            }
            drainStderr(owned);
            Log.i(TAG, "touch gaze stream started on " + path);
            readLoop(owned);
        } catch (Throwable t) {
            Log.w(TAG, "touch gaze stream failed: " + t.getMessage());
        } finally {
            synchronized (this) {
                if (thread == Thread.currentThread()) {
                    if (lastEmitAt == 0) cachedPath = null;
                    process = null;
                    thread = null;
                    running = false;
                }
            }
            if (owned != null) owned.destroy();
        }
    }
    /** getevent errors go to stderr; an undrained pipe can also block it. */
    private void drainStderr(Process p) {
        Thread t = new Thread(() -> {
            try (BufferedReader err = new BufferedReader(new InputStreamReader(
                    p.getErrorStream(), StandardCharsets.UTF_8))) {
                String line;
                boolean logged = false;
                while ((line = err.readLine()) != null) {
                    if (!logged && !line.trim().isEmpty()) {
                        Log.w(TAG, "touch gaze getevent: " + line.trim());
                        logged = true;
                    }
                }
            } catch (Exception ignored) {
            }
        }, "dost-touch-gaze-err");
        t.setDaemon(true);
        t.start();
    }

    /** Finds the touchscreen evdev node and its ABS_MT ranges. */
    private boolean discover() {
        try {
            // getevent -pl prints every device's info and then keeps
            // streaming events — it never exits on its own. The exec
            // therefore always ends by timeout with exitCode -1; the
            // device info is already in stdout by then and must be
            // parsed anyway. (Requiring exitCode 0 here silently killed
            // discovery on device: no stream, no log, retry forever.)
            ShizukuShell.Result r = ShizukuShell.exec(ctx, "getevent -pl", 1500, 256 * 1024);
            if (r.stdout == null || !r.stdout.contains("add device")) {
                Log.w(TAG, "touch gaze discovery: no device info (exit=" + r.exitCode
                        + " timedOut=" + r.timedOut + " stderr="
                        + (r.stderr == null ? "" : r.stderr.trim()) + ")");
                return false;
            }
            String path = null;
            int maxX = 0, maxY = 0;
            boolean direct = false;
            boolean tracking = false;
            String bestPath = null;
            int bestMaxX = 0, bestMaxY = 0;
            long bestArea = -1;
            for (String line : r.stdout.split("\n")) {
                String s = line.trim();
                if (s.startsWith("add device")) {
                    // Flush the previous device block.
                    if (path != null && maxX > 0 && maxY > 0) {
                        long area = score(maxX, maxY, direct, tracking);
                        if (area > bestArea) {
                            bestArea = area;
                            bestPath = path;
                            bestMaxX = maxX;
                            bestMaxY = maxY;
                        }
                    }
                    int colon = s.lastIndexOf(':');
                    path = colon >= 0 ? s.substring(colon + 1).trim() : null;
                    maxX = 0;
                    maxY = 0;
                    direct = false;
                    tracking = false;
                } else if (s.contains("ABS_MT_TRACKING_ID")) {
                    tracking = true;
                } else if (s.contains("ABS_MT_POSITION_X")) {
                    maxX = parseMax(s);
                } else if (s.contains("ABS_MT_POSITION_Y")) {
                    maxY = parseMax(s);
                } else if (s.contains("ABS_X") && maxX == 0) {
                    maxX = parseMax(s);
                } else if (s.contains("ABS_Y") && maxY == 0) {
                    maxY = parseMax(s);
                } else if (s.contains("INPUT_PROP_DIRECT")) {
                    direct = true;
                }
            }
            if (path != null && maxX > 0 && maxY > 0) {
                long area = score(maxX, maxY, direct, tracking);
                if (area > bestArea) {
                    bestPath = path;
                    bestMaxX = maxX;
                    bestMaxY = maxY;
                }
            }
            if (bestPath == null) {
                Log.w(TAG, "touch gaze: no touchscreen evdev node found");
                return false;
            }
            synchronized (this) {
                if (thread != Thread.currentThread()) return false;
                cachedMaxX = bestMaxX;
                cachedMaxY = bestMaxY;
                cachedPath = bestPath;
            }
            Log.i(TAG, "touch gaze node " + bestPath + " max " + bestMaxX + "x" + bestMaxY);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "touch gaze discovery failed: " + t.getMessage());
            return false;
        }
    }

    private static long score(int maxX, int maxY, boolean direct, boolean tracking) {
        long s = (long) maxX * maxY;
        if (tracking) s += Long.MAX_VALUE / 4;
        if (direct) s += Long.MAX_VALUE / 2;
        return s;
    }

    private static int parseMax(String line) {
        int i = line.indexOf("max ");
        if (i < 0) i = line.indexOf("max=");
        if (i < 0) return 0;
        int j = i + 4;
        int k = j;
        while (k < line.length() && Character.isDigit(line.charAt(k))) k++;
        try {
            return Integer.parseInt(line.substring(j, k));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private void readLoop(Process p) throws Exception {
        BufferedReader in = new BufferedReader(
                new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
        int slot = 0;
        int followSlot = -1;
        int curX = -1, curY = -1;
        boolean dirty = false;
        long lastEmitAt = 0;
        String line;
        while (thread == Thread.currentThread() && (line = in.readLine()) != null) {
                if (thread != Thread.currentThread()) return;
            // "[ 1234.567890] /dev/input/event2: EV_ABS ABS_MT_POSITION_X 000002bc"
            int sp = line.lastIndexOf(' ');
            if (sp < 0) continue;
            String code;
            int codeEnd = sp;
            int codeStart = line.lastIndexOf(' ', codeEnd - 1);
            if (codeStart < 0) continue;
            code = line.substring(codeStart + 1, codeEnd);
            long value;
            try {
                value = Long.parseLong(line.substring(sp + 1).trim(), 16);
            } catch (NumberFormatException e) {
                continue;
            }
            switch (code) {
                case "ABS_MT_SLOT":
                    slot = (int) value;
                    break;
                case "ABS_MT_TRACKING_ID":
                    if (value == 0xFFFFFFFFL || value == -1) {
                        if (slot == followSlot) {
                            followSlot = -1;
                            curX = -1;
                            curY = -1;
                            listener.onRelease();
                        }
                    } else if (followSlot < 0) {
                        followSlot = slot;
                        curX = -1;
                        curY = -1;
                    }
                    break;
                case "ABS_MT_POSITION_X":
                    if (slot == followSlot) {
                        curX = (int) value;
                        dirty = true;
                    }
                    break;
                case "ABS_MT_POSITION_Y":
                    if (slot == followSlot) {
                        curY = (int) value;
                        dirty = true;
                    }
                    break;
                case "ABS_X": // single-touch panels without MT axes
                    if (followSlot < 0) followSlot = 0;
                    curX = (int) value;
                    dirty = true;
                    break;
                case "ABS_Y":
                    if (followSlot < 0) followSlot = 0;
                    curY = (int) value;
                    dirty = true;
                    break;
                case "BTN_TOUCH":
                    if (value == 0 && followSlot >= 0) {
                        followSlot = -1;
                        curX = -1;
                        curY = -1;
                        listener.onRelease();
                    }
                    break;
                case "SYN_REPORT":
                    if (dirty && followSlot >= 0 && curX >= 0 && curY >= 0) {
                        long now = SystemClock.uptimeMillis();
                        if (now - lastEmitAt >= 16) {
                            if (this.lastEmitAt == 0) {
                                Log.i(TAG, "touch gaze first position received");
                            }
                            lastEmitAt = now;
                            this.lastEmitAt = now;
                            dirty = false;
                            listener.onTouch(
                                    clamp01(curX / (float) cachedMaxX),
                                    clamp01(curY / (float) cachedMaxY));
                        }
                    }
                    break;
                default:
                    break;
            }
        }
    }

    private static float clamp01(float v) {
        return v < 0f ? 0f : Math.min(v, 1f);
    }
}
