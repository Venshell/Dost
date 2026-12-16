package com.dost.driver;

import android.content.Context;
import android.content.pm.PackageManager;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import moe.shizuku.server.IRemoteProcess;
import moe.shizuku.server.IShizukuService;
import org.json.JSONObject;
import rikka.shizuku.Shizuku;
import rikka.shizuku.ShizukuRemoteProcess;

/**
 * Optional Shizuku backend: shell-level access (uid 2000) without root, for
 * apps whose accessibility tree is empty and where text injection through
 * accessibility fails. Off by default; the user enables it in Settings and
 * grants Shizuku permission there. Every entry point re-checks both, so
 * turning the switch off or revoking in Shizuku takes effect immediately.
 */
final class ShizukuShell {
    static final int MAX_OUTPUT_CHARS = 64 * 1024;
    static final int MAX_DUMP_CHARS = 192 * 1024;
    private static final int PERMISSION_REQUEST_CODE = 0x5a49; // "ZI"

    private ShizukuShell() {
    }

    static boolean binderAlive() {
        try {
            return Shizuku.pingBinder();
        } catch (Throwable t) {
            return false;
        }
    }

    static boolean permissionGranted() {
        try {
            return binderAlive()
                    && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Server uid (0 root / 2000 shell), -1 when unknown. */
    static int uid() {
        try {
            return binderAlive() ? Shizuku.getUid() : -1;
        } catch (Throwable t) {
            return -1;
        }
    }

    /** Asks Shizuku for permission; the system dialog is Shizuku's own. No-op when not running. */
    static void requestPermission() {
        try {
            if (binderAlive() && !permissionGranted()) {
                Shizuku.requestPermission(PERMISSION_REQUEST_CODE);
            }
        } catch (Throwable ignored) {
        }
    }

    static JSONObject statusJson(Context ctx) throws Exception {
        JSONObject o = new JSONObject();
        o.put("enabled", Prefs.shizukuEnabled(ctx));
        o.put("binder_alive", binderAlive());
        o.put("permission_granted", permissionGranted());
        return o;
    }

    static void requireReady(Context ctx) throws BridgeException {
        if (!Prefs.shizukuEnabled(ctx)) {
            throw BridgeException.notSent("shizuku_disabled",
                    "The Shizuku backend is off. The user can enable it in Dost Settings.");
        }
        if (!binderAlive()) {
            throw BridgeException.notSent("shizuku_unavailable",
                    "Shizuku is not running on the phone. Start it (wireless debugging) and retry.");
        }
        if (!permissionGranted()) {
            throw BridgeException.notSent("shizuku_permission_denied",
                    "Dost has no Shizuku permission. The user can grant it in Dost Settings.");
        }
    }

    /**
     * Starts one process with the Shizuku identity. The caller owns the
     * returned process and its streams. Readiness is the caller's check:
     * {@link #requireReady} first, like {@link #exec} does.
     */
    static Process newProcess(String[] argv, String[] env) throws BridgeException {
        IShizukuService service = IShizukuService.Stub.asInterface(Shizuku.getBinder());
        if (service == null) {
            throw BridgeException.notSent("shizuku_unavailable", "Shizuku binder is gone.");
        }
        try {
            IRemoteProcess remote = service.newProcess(argv, env, null);
            // ShizukuRemoteProcess's constructor is package-private in the
            // published API; reflect it rather than depend on parcel layout.
            java.lang.reflect.Constructor<ShizukuRemoteProcess> ctor =
                    ShizukuRemoteProcess.class.getDeclaredConstructor(IRemoteProcess.class);
            ctor.setAccessible(true);
            return ctor.newInstance(remote);
        } catch (Exception e) {
            throw BridgeException.notSent("shizuku_exec_failed", String.valueOf(e.getMessage()));
        }
    }

    static final class Result {
        int exitCode = -1;
        String stdout = "";
        String stderr = "";
        boolean timedOut;
        boolean truncated;
    }

    /**
     * Runs one shell command through Shizuku's remote process. Output is
     * capped; on timeout the process is destroyed. The command itself is
     * never logged (it is caller-chosen text).
     */
    static Result exec(Context ctx, String command, long timeoutMs, int maxChars)
            throws BridgeException {
        requireReady(ctx);
        if (command == null || command.trim().isEmpty()) {
            throw BridgeException.notSent("invalid_args", "command is required.");
        }
        Process process = newProcess(new String[] {"sh", "-c", command}, null);

        Result result = new Result();
        StreamCollector out = new StreamCollector(process.getInputStream(), maxChars);
        StreamCollector err = new StreamCollector(process.getErrorStream(), maxChars);
        Thread outThread = new Thread(out, "shizuku-stdout");
        Thread errThread = new Thread(err, "shizuku-stderr");
        outThread.setDaemon(true);
        errThread.setDaemon(true);
        outThread.start();
        errThread.start();
        try {
            if (process instanceof ShizukuRemoteProcess) {
                result.timedOut = !((ShizukuRemoteProcess) process)
                        .waitForTimeout(timeoutMs, TimeUnit.MILLISECONDS);
            } else {
                result.timedOut = !process.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
            }
            if (result.timedOut) {
                process.destroy();
            } else {
                result.exitCode = process.exitValue();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            process.destroy();
            throw BridgeException.unknown("shizuku_interrupted", "Interrupted while waiting for the command.");
        }
        joinQuietly(outThread);
        joinQuietly(errThread);
        result.stdout = Prefs.redactOwnSecrets(out.text());
        result.stderr = Prefs.redactOwnSecrets(err.text());
        result.truncated = out.truncated || err.truncated;
        return result;
    }

    private static void joinQuietly(Thread t) {
        try {
            t.join(2000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static final class StreamCollector implements Runnable {
        private final InputStream in;
        private final int maxChars;
        private final ByteArrayOutputStream buf = new ByteArrayOutputStream();
        volatile boolean truncated;

        StreamCollector(InputStream in, int maxChars) {
            this.in = in;
            this.maxChars = maxChars;
        }

        @Override
        public void run() {
            byte[] chunk = new byte[8192];
            try {
                int n;
                while ((n = in.read(chunk)) > 0) {
                    if (buf.size() < maxChars) {
                        int keep = Math.min(n, maxChars - buf.size());
                        buf.write(chunk, 0, keep);
                        if (keep < n) truncated = true;
                    } else {
                        truncated = true;
                    }
                }
            } catch (Exception ignored) {
            }
        }

        String text() {
            return new String(buf.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    static JSONObject resultJson(Result r) throws Exception {
        JSONObject o = new JSONObject();
        o.put("outcome", r.timedOut ? BridgeException.UNKNOWN : BridgeException.SENT);
        o.put("exit_code", r.exitCode);
        o.put("stdout", r.stdout);
        o.put("stderr", r.stderr);
        if (r.timedOut) o.put("timed_out", true);
        if (r.truncated) o.put("truncated", true);
        return o;
    }
}
