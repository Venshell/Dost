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
    private volatile Process process;
    private Thread thread;
    // Discovered once per process lifetime; the panel does not change.
    private static String cachedPath;
    private static int cachedMaxX;
    private static int cachedMaxY;

    TouchGazeTracker(Context ctx, Listener listener) {
        this.ctx = ctx.getApplicationContext();
        this.listener = listener;
    }

    boolean isRunning() {
        return running;
    }

    /** Starts the reader if not already running. Safe to call repeatedly. */
    synchronized void start() {
        if (running) return;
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
        try {
            if (cachedPath == null && !discover()) return;
            Process p = ShizukuShell.newProcess(
                    new String[] {"getevent", "-lt", cachedPath}, null);
            process = p;
            if (!running) {
                p.destroy();
                return;
            }
            Log.i(TAG, "touch gaze stream started on " + cachedPath);
            readLoop(p);
        } catch (Throwable t) {
            Log.w(TAG, "touch gaze stream failed: " + t.getMessage());
        } finally {
            Process p = process;
            process = null;
            if (p != null) p.destroy();
            running = false;
        }
    }

    /** Finds the touchscreen evdev node and its ABS_MT ranges. */
    private boolean discover() {
        try {
            ShizukuShell.Result r = ShizukuShell.exec(ctx, "getevent -pl", 4000, 128 * 1024);
            if (r.exitCode != 0 || r.stdout == null) return false;
            String path = null;
            int maxX = 0, maxY = 0;
            boolean direct = false;
            String bestPath = null;
            int bestMaxX = 0, bestMaxY = 0;
            long bestArea = -1;
            for (String line : r.stdout.split("\n")) {
                String s = line.trim();
                if (s.startsWith("add device")) {
                    // Flush the previous device block.
                    if (path != null && maxX > 0 && maxY > 0) {
                        long area = (long) maxX * maxY + (direct ? Long.MAX_VALUE / 2 : 0);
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
                } else if (s.contains("ABS_MT_POSITION_X")) {
                    maxX = parseMax(s);
                } else if (s.contains("ABS_MT_POSITION_Y")) {
                    maxY = parseMax(s);
                } else if (s.contains("INPUT_PROP_DIRECT")) {
                    direct = true;
                }
            }
            if (path != null && maxX > 0 && maxY > 0) {
                long area = (long) maxX * maxY + (direct ? Long.MAX_VALUE / 2 : 0);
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
            cachedPath = bestPath;
            cachedMaxX = bestMaxX;
            cachedMaxY = bestMaxY;
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "touch gaze discovery failed: " + t.getMessage());
            return false;
        }
    }

    private static int parseMax(String line) {
        int i = line.indexOf("max ");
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
        while (running && (line = in.readLine()) != null) {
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
                            lastEmitAt = now;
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
