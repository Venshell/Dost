package com.dost.driver;

import android.content.Context;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * App-side owner of the virtual-display probe process.
 *
 * <p>One session at a time: the probe is spawned through Shizuku as an
 * {@code app_process} running {@link VirtualDisplayMain} from this APK, and
 * requests travel as JSON lines over its stdin/stdout, correlated by id.
 * Requests are serialized, because the probe answers them one at a time and
 * a screenshot response can be large. The probe's stderr is kept as a small
 * ring buffer for diagnostics. When the process dies (EOF on stdout), the
 * session is marked dead and the next start spawns a fresh probe.
 */
final class VirtualDisplayClient {
    private static final VirtualDisplayClient INSTANCE = new VirtualDisplayClient();
    private static final int STDERR_LINES = 50;
    /** A virtual session left alone this long is stopped, display and probe. */
    static final long IDLE_TIMEOUT_MS = 30 * 60 * 1000L;

    static VirtualDisplayClient get() {
        return INSTANCE;
    }

    private final Object requestLock = new Object();
    // Reader death must wake an RPC even while it holds requestLock.
    private final Object lifecycle = new Object();
    private final AtomicLong nextId = new AtomicLong(1);
    private final Map<Long, CompletableFuture<JSONObject>> pending = new ConcurrentHashMap<>();
    private final ArrayDeque<String> stderrTail = new ArrayDeque<>();

    private volatile Process process;
    private volatile BufferedWriter stdin;
    private volatile boolean alive;
    private volatile String deathNote;
    // Death/restart bookkeeping: a probe that died with a display up is
    // restarted once on the next start, and status keeps saying so instead
    // of silently presenting a fresh session.
    private volatile String lastDeathNote;
    private volatile long lastDeathAtMs;
    private volatile boolean displayWasRunning;
    private volatile boolean restartedAfterDeath;
    private volatile String lastStopReason;
    private volatile boolean idleWatcherStarted;
    private volatile boolean orientationWatcherStarted;
    private volatile String lastOrientationSwitch;
    private volatile int lastDisplayId = -1;

    // Session continuity for the agent across turns: when the display
    // started, the last virtual tool used, and the last screenshot's
    // dimensions for coord_space:"screenshot" scaling.
    private volatile long displayStartedAtMs;
    private volatile String lastActionTool;
    private volatile long lastActionAtMs;
    private volatile int lastShotDisplayWidth;
    private volatile int lastShotDisplayHeight;
    private volatile int lastShotImageWidth;
    private volatile int lastShotImageHeight;

    private VirtualDisplayClient() {
    }

    boolean isAlive() {
        return alive && process != null;
    }

    /** Last display id the probe reported, -1 before the first start. */
    int displayId() {
        return lastDisplayId;
    }

    /** True while a display session is (or was, until stopped) up. */
    boolean wasDisplayRunning() {
        return displayWasRunning;
    }

    String lastActionLabel() {
        return lastActionTool == null ? "" : lastActionTool;
    }

    /**
     * Spawns the probe if needed and waits for it to answer a ping. The
     * Shizuku switch and permission are re-checked on every call, like the
     * shell backend, so turning the switch off blocks new sessions at once.
     */
    void ensureProbe(Context ctx) throws Exception {
        ShizukuShell.requireReady(ctx);
        synchronized (requestLock) {
            if (isAlive()) return;
            if (displayWasRunning && lastDeathNote != null) restartedAfterDeath = true;
            Process spawned;
            synchronized (lifecycle) {
                spawnLocked(ctx);
                spawned = process;
            }
            try {
                request("ping", new JSONObject(), 10_000);
                startIdleWatcher();
                startOrientationWatcher();
            } catch (Exception e) {
                markDead(spawned, "probe did not answer ping: " + rootMessage(e));
                spawned.destroy();
                throw e;
            }
        }
    }

    private void spawnLocked(Context ctx) throws Exception {
        String apk = ctx.getApplicationInfo().sourceDir;
        // Spawn through sh with no env override: passing an env array to
        // Shizuku replaces the whole environment, and app_process exits
        // silently without BOOTCLASSPATH & friends. Inheriting the Shizuku
        // process env (full init env) and overriding only CLASSPATH works.
        Process spawned = ShizukuShell.newProcess(
                new String[] {"sh", "-c",
                        "CLASSPATH='" + apk + "' exec app_process /system/bin "
                                + "com.dost.driver.VirtualDisplayMain"},
                null);
        process = spawned;
        stdin = new BufferedWriter(new OutputStreamWriter(
                spawned.getOutputStream(), StandardCharsets.UTF_8));
        alive = true;
        deathNote = null;
        lastStopReason = null;
        synchronized (stderrTail) {
            stderrTail.clear();
        }
        Thread reader = new Thread(() -> readLoop(spawned), "dost-vd-stdout");
        reader.setDaemon(true);
        reader.start();
        Thread errors = new Thread(() -> stderrLoop(spawned), "dost-vd-stderr");
        errors.setDaemon(true);
        errors.start();
    }

    private void readLoop(Process spawned) {
        String reason = "probe process exited";
        try (BufferedReader in = new BufferedReader(new InputStreamReader(
                spawned.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = in.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty()) continue;
                JSONObject response;
                try {
                    response = new JSONObject(line);
                } catch (Exception e) {
                    noteStderr("unparsable probe output: " + shorten(line));
                    continue;
                }
                CompletableFuture<JSONObject> future = pending.remove(response.optLong("id", -1));
                if (future != null) future.complete(response);
            }
        } catch (Exception e) {
            reason = "probe stdout closed: " + e;
        } finally {
            markDead(spawned, reason);
        }
    }

    private void stderrLoop(Process spawned) {
        try (BufferedReader in = new BufferedReader(new InputStreamReader(
                spawned.getErrorStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = in.readLine()) != null) {
                noteStderr(Prefs.redactOwnSecrets(line));
            }
        } catch (Exception ignored) {
        }
    }

    private void noteStderr(String line) {
        synchronized (stderrTail) {
            stderrTail.addLast(line);
            while (stderrTail.size() > STDERR_LINES) stderrTail.removeFirst();
        }
    }

    // No requestLock here: a request holding it may be waiting on a future
    // that only this death notice can complete.
    private void markDead(Process spawned, String note) {
        synchronized (lifecycle) {
            if (spawned == null || process != spawned) return;
            clearProbeLocked(note);
        }
    }

    private void clearProbeLocked(String note) {
        alive = false;
        deathNote = note;
        if (note != null && lastStopReason == null) {
            lastDeathNote = note;
            lastDeathAtMs = System.currentTimeMillis();
        }
        process = null;
        stdin = null;
        displayStartedAtMs = 0;
        for (Map.Entry<Long, CompletableFuture<JSONObject>> entry : pending.entrySet()) {
            if (pending.remove(entry.getKey(), entry.getValue())) {
                entry.getValue().completeExceptionally(new IllegalStateException(note));
            }
        }
    }

    /**
     * Sends one command and waits for its response. Probe errors become
     * {@link BridgeException}s carrying the probe's error code; a timeout is
     * {@code unknown}, because the command may still run in the probe.
     */
    JSONObject request(String cmd, JSONObject params, long timeoutMs) throws Exception {
        synchronized (requestLock) {
            if (!isAlive()) {
                throw BridgeException.notSent("virtual_probe_dead",
                        "The virtual display probe is not running"
                                + (deathNote == null ? "." : ": " + deathNote)
                                + " Call vdisplay_create to start it.");
            }
            long id = nextId.getAndIncrement();
            JSONObject request = new JSONObject(params.toString());
            request.put("id", id);
            request.put("cmd", cmd);
            CompletableFuture<JSONObject> future = new CompletableFuture<>();
            Process owner;
            BufferedWriter writer;
            synchronized (lifecycle) {
                owner = process;
                writer = stdin;
                if (owner == null || writer == null) {
                    throw BridgeException.notSent("virtual_probe_dead", "Probe exited before send.");
                }
                pending.put(id, future);
            }
            try {
                writer.write(request.toString());
                writer.write('\n');
                writer.flush();
            } catch (Exception e) {
                pending.remove(id);
                markDead(owner, "writing to the probe failed: " + e);
                owner.destroy();
                throw BridgeException.unknown("virtual_probe_dead",
                        "Writing to the virtual display probe failed: " + e);
            }
            JSONObject response;
            try {
                response = future.get(timeoutMs, TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                pending.remove(id);
                throw BridgeException.unknown("virtual_timeout",
                        "The virtual display probe did not answer " + cmd + " within "
                                + timeoutMs + "ms; it may still be running.");
            } catch (Exception e) {
                pending.remove(id);
                if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                throw BridgeException.unknown("virtual_probe_dead",
                        "The virtual display probe died during " + cmd + ": "
                                + rootMessage(e));
            }
            if (!response.optBoolean("ok", false)) {
                String code = response.optString("error_code", "virtual_failed");
                String message = response.optString("error", code);
                if ("not_sent".equals(response.optString("outcome"))) {
                    throw BridgeException.notSent(code, message);
                }
                throw BridgeException.unknown(code, message);
            }
            JSONObject result = response.optJSONObject("result");
            if (result != null && result.has("display_id")) {
                lastDisplayId = result.optInt("display_id", lastDisplayId);
            }
            return result == null ? new JSONObject() : result;
        }
    }

    /** Status without spawning: a dead or never-started probe says so. */
    JSONObject statusJson(Context ctx) throws Exception {
        JSONObject o = new JSONObject();
        o.put("process_alive", isAlive());
        o.put("shizuku", ShizukuShell.statusJson(ctx));
        if (isAlive()) {
            try {
                JSONObject probe = request("status", new JSONObject(), 10_000);
                for (java.util.Iterator<String> it = probe.keys(); it.hasNext(); ) {
                    String key = it.next();
                    o.put(key, probe.get(key));
                }
            } catch (Exception e) {
                o.put("process_alive", isAlive());
                o.put("running", false);
                o.put("display_id", -1);
                o.put("status_error", rootMessage(e));
            }
        } else {
            o.put("running", false);
            o.put("display_id", -1);
            if (deathNote != null) o.put("death_note", deathNote);
        }
        o.put("orientation_auto", true);
        if (lastOrientationSwitch != null) o.put("last_orientation_switch", lastOrientationSwitch);
        if (o.optBoolean("running", false) && displayStartedAtMs > 0) {
            o.put("uptime_ms", System.currentTimeMillis() - displayStartedAtMs);
        }
        o.put("idle_timeout_ms", IDLE_TIMEOUT_MS);
        if (lastActionAtMs > 0) {
            o.put("idle_ms", Math.max(0, System.currentTimeMillis() - lastActionAtMs));
        }
        if (lastDeathNote != null) {
            o.put("last_death_note", lastDeathNote);
            o.put("last_death_at_ms", lastDeathAtMs);
        }
        if (restartedAfterDeath) o.put("restarted_after_death", true);
        if (lastStopReason != null) o.put("last_stop_reason", lastStopReason);
        if (lastActionTool != null) {
            JSONObject last = new JSONObject();
            last.put("tool", lastActionTool);
            last.put("ts", lastActionAtMs);
            o.put("last_action", last);
        }
        o.put("probe_stderr_tail", stderrJson());
        return o;
    }

    void noteAction(String tool) {
        lastActionTool = tool;
        lastActionAtMs = System.currentTimeMillis();
    }

    void noteDisplayStarted(boolean alreadyRunning) {
        displayWasRunning = true;
        if (!alreadyRunning || displayStartedAtMs == 0) {
            displayStartedAtMs = System.currentTimeMillis();
        }
        if (!alreadyRunning) {
            lastShotImageWidth = 0;
            lastShotImageHeight = 0;
        }
    }

    void noteDisplayStopped() {
        displayWasRunning = false;
        lastOrientationSwitch = null;
        restartedAfterDeath = false;
        displayStartedAtMs = 0;
        lastShotImageWidth = 0;
        lastShotImageHeight = 0;
    }

    void noteScreenshot(int displayWidth, int displayHeight, int imageWidth, int imageHeight) {
        lastShotDisplayWidth = displayWidth;
        lastShotDisplayHeight = displayHeight;
        lastShotImageWidth = imageWidth;
        lastShotImageHeight = imageHeight;
    }

    /** Scales a point from the last virtual screenshot image to display pixels. */
    int[] scaleScreenshotPoint(int x, int y) throws BridgeException {
        if (lastShotImageWidth <= 0 || lastShotImageHeight <= 0) {
            throw BridgeException.notSent("no_screenshot",
                    "coord_space \"screenshot\" needs a vdisplay_screenshot taken first.");
        }
        return new int[] {
                (int) Math.round((double) x * lastShotDisplayWidth / lastShotImageWidth),
                (int) Math.round((double) y * lastShotDisplayHeight / lastShotImageHeight)};
    }

    JSONArray stderrJson() {
        JSONArray arr = new JSONArray();
        synchronized (stderrTail) {
            for (String line : stderrTail) arr.put(line);
        }
        return arr;
    }

    /**
     * Stops the display and the probe process. Deliberately not gated on the
     * Shizuku switch: if the user turned the backend off while a display is
     * up, stopping it must still work.
     */
    /** Restart info for the start result, consumed once reported. */
    JSONObject consumeRestartInfo() throws Exception {
        JSONObject o = new JSONObject();
        if (restartedAfterDeath) {
            o.put("restarted_after_death", true);
            if (lastDeathNote != null) o.put("previous_death_note", lastDeathNote);
        }
        return o;
    }

    private void startIdleWatcher() {
        if (idleWatcherStarted) return;
        idleWatcherStarted = true;
        Thread watcher = new Thread(() -> {
            while (true) {
                try {
                    Thread.sleep(30_000);
                } catch (InterruptedException e) {
                    return;
                }
                if (!isAlive() || !displayWasRunning || lastActionAtMs == 0) continue;
                if (System.currentTimeMillis() - lastActionAtMs < IDLE_TIMEOUT_MS) continue;
                try {
                    synchronized (requestLock) {
                        if (!isAlive() || !displayWasRunning
                                || System.currentTimeMillis() - lastActionAtMs < IDLE_TIMEOUT_MS) continue;
                        stop("idle_timeout");
                        noteDisplayStopped();
                    }
                } catch (Exception ignored) {
                    // The next virtual tool will surface a dead probe.
                }
            }
        }, "dost-vd-idle");
        watcher.setDaemon(true);
        watcher.start();
    }

    /**
     * Orientation adaptation: poll the virtual display's foreground
     * window shape once a second; when it disagrees with the display
     * shape for two consecutive polls (debounce against launch
     * transients) and at least 3s passed since the last switch, resize
     * the display in place (same display id, tasks keep state). The
     * preview window follows the new aspect from screenshot meta, and
     * screenshot coordinate scaling is invalidated so stale points are
     * refused instead of landing transposed.
     */
    private void startOrientationWatcher() {
        if (orientationWatcherStarted) return;
        orientationWatcherStarted = true;
        Thread watcher = new Thread(() -> {
            Boolean pendingWants = null;
            int pendingCount = 0;
            long lastSwitchAt = 0;
            while (true) {
                try {
                    Thread.sleep(1000);
                } catch (InterruptedException e) {
                    return;
                }
                try {
                    if (!isAlive() || !displayWasRunning || lastDisplayId < 0) {
                        pendingWants = null;
                        pendingCount = 0;
                        continue;
                    }
                    PhoneAccessibilityService svc = PhoneAccessibilityService.instance;
                    if (svc == null) continue;
                    String[] pkg = new String[1];
                    Boolean wants = svc.virtualDisplayWantsLandscape(lastDisplayId, pkg);
                    if (wants == null) {
                        pendingWants = null;
                        pendingCount = 0;
                        continue;
                    }
                    JSONObject st = request("status", new JSONObject(), 5_000);
                    int w = st.optInt("width", 0);
                    int h = st.optInt("height", 0);
                    int d = st.optInt("dpi", 0);
                    if (w <= 0 || h <= 0 || d <= 0) continue;
                    boolean landscape = w > h;
                    if (wants == landscape) {
                        pendingWants = null;
                        pendingCount = 0;
                        continue;
                    }
                    if (wants.equals(pendingWants)) pendingCount++;
                    else {
                        pendingWants = wants;
                        pendingCount = 1;
                    }
                    if (pendingCount < 2) continue;
                    if (System.currentTimeMillis() - lastSwitchAt < 3000) continue;
                    JSONObject params = new JSONObject();
                    params.put("width", h);
                    params.put("height", w);
                    params.put("dpi", d);
                    JSONObject out = request("resize", params, 10_000);
                    lastSwitchAt = System.currentTimeMillis();
                    pendingWants = null;
                    pendingCount = 0;
                    lastShotImageWidth = 0;
                    lastShotImageHeight = 0;
                    lastOrientationSwitch = (wants ? "landscape" : "portrait")
                            + " for " + (pkg[0] == null ? "?" : pkg[0])
                            + " -> " + out.optInt("width", h) + "x" + out.optInt("height", w);
                    android.util.Log.i("Dost", "vdisplay orientation " + lastOrientationSwitch);
                } catch (Exception ignored) {
                    // Next poll retries; a dead probe is surfaced by tools.
                    pendingWants = null;
                    pendingCount = 0;
                }
            }
        }, "dost-vd-orient");
        watcher.setDaemon(true);
        watcher.start();
    }

    JSONObject stop() throws Exception {
        return stop("requested");
    }

    JSONObject stop(String reason) throws Exception {
        synchronized (requestLock) {
            return stopLocked(reason);
        }
    }

    private JSONObject stopLocked(String reason) throws Exception {
        lastStopReason = reason;
        JSONObject o = new JSONObject();
        if (!isAlive()) {
            o.put("stopped", false);
            o.put("process_alive", false);
            if (deathNote != null) o.put("death_note", deathNote);
            return o;
        }
        try {
            JSONObject stopped = request("stop_display", new JSONObject(), 10_000);
            o.put("stopped", stopped.optBoolean("stopped", false));
            o.put("display_id", stopped.optInt("display_id", -1));
            JSONArray wasVisible = stopped.optJSONArray("was_visible_packages");
            o.put("was_visible_packages", wasVisible == null ? new JSONArray() : wasVisible);
        } catch (BridgeException e) {
            o.put("stopped", false);
            o.put("stop_error", e.getMessage());
        }
        Process spawned = process;
        try {
            request("quit", new JSONObject(), 3_000);
        } catch (Exception ignored) {
            // The process may already be gone; destroy below settles it.
        }
        if (spawned != null) {
            markDead(spawned, "probe stopped: " + reason);
            spawned.destroy();
        }
        o.put("process_alive", false);
        o.put("stop_reason", reason);
        o.put("probe_stderr_tail", stderrJson());
        return o;
    }

    private static String shorten(String s) {
        return s.length() > 120 ? s.substring(0, 120) + "…" : s;
    }

    private static String rootMessage(Throwable t) {
        Throwable cause = t;
        while (cause.getCause() != null) cause = cause.getCause();
        return String.valueOf(cause.getMessage() == null ? cause : cause.getMessage());
    }
}
