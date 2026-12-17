package com.dost.driver;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RectF;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.ImageDecoder;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.util.DisplayMetrics;
import android.view.Surface;
import android.util.Base64;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.File;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Touchable floating UI in TYPE_ACCESSIBILITY_OVERLAY windows (the same
 * overlay type AgentOverlay uses; no SYSTEM_ALERT_WINDOW): a customizable
 * ball, a virtual-display preview mini-window, and the bottom approval
 * card. The ball icon is user/agent supplied (static or animated image in
 * app-private storage); the shipped default is a neutral dot, no character
 * art is bundled. Preview windows are keyed by display_id so a second
 * virtual display only needs its cap raised, not a rewrite.
 */
final class FloatingUi {
    private static final String TAG = "Dost";
    static final String BALL_DIR = "ball";
    /** Icon states an agent may upload; the ball picks working/idle/default live. */
    static final String[] ICON_STATES =
            {"default", "idle", "working", "waking", "making", "milestone"};

    private final AccessibilityService service;
    private final WindowManager wm;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService bg = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "dost-floating");
        t.setDaemon(true);
        return t;
    });
    private final Map<Integer, PreviewWindow> previews = new ConcurrentHashMap<>();

    private FrameLayout ballView;
    private ImageView ballIcon;
    private ExpressionBallView ballFace;
    private FullModeDotView ballDot;
    private WindowManager.LayoutParams ballLp;
    private boolean ballShown;
    private boolean destroyed;
    private boolean suppressedForScreenshot;
    private volatile long lastAgentActionAtMs;
    private volatile String lastActionLabel = "";
    private String shownIconKey = "";
    // Background-contrast state: sampled main-screen colour around the ball
    // picks a light or dark body so the ball never blends into the app
    // behind it. Hysteresis + colour lerp keep switches from flickering.
    private volatile boolean bgDark;
    private volatile boolean bgKnown;
    private volatile boolean sampling;
    private long lastSampleAt;
    private int lastSampleX = Integer.MIN_VALUE;
    private int lastSampleY = Integer.MIN_VALUE;
    private long ballSettledAt;
    // Touch gaze: the eyes look toward the user's finger. Tier 2/3 reads
    // the real finger position from evdev via TouchGazeTracker; tier 1
    // approximates from accessibility click/focus bounds (see
    // onAccessibilityTouchPoint). Coordinates live only in these fields
    // long enough to compute a direction.
    private TouchGazeTracker gazeTracker;
    private long gazeRetryAt;
    /** Last seen ball_gaze pref, so turning it off releases the gaze once. */
    private boolean lastGazeEnabled = true;
    /** Last seen ball_free_move pref, so turning it off snaps once. */
    private boolean lastFreeMoveEnabled = false;
    private int displayRotation = Surface.ROTATION_0;
    private final java.util.concurrent.atomic.AtomicBoolean gazePostQueued =
            new java.util.concurrent.atomic.AtomicBoolean();
    private volatile float pendingGazeX;
    private volatile float pendingGazeY;
    private volatile boolean pendingGazeHeld;

    FloatingUi(AccessibilityService service) {
        this.service = service;
        this.wm = (WindowManager) service.getSystemService(Context.WINDOW_SERVICE);
    }

    void start() {
        ui.post(this::tick);
    }

    void destroy() {
        destroyed = true;
        if (gazeTracker != null) gazeTracker.stop();
        ui.removeCallbacksAndMessages(null);
        hideBall();
        for (PreviewWindow p : previews.values()) p.hide();
        previews.clear();
        ApprovalGate.get().detachUi(this);
    }

    void noteAgentAction(String label) {
        lastAgentActionAtMs = System.currentTimeMillis();
        if (label != null && !label.isEmpty()) lastActionLabel = label;
        ui.post(this::refreshBall);
    }

    /**
     * Agent released control (dost_release_control): the ball's working
     * state and the preview marquee key off lastAgentActionAtMs, so zero
     * it instead of letting the 15s window run out.
     */
    void noteAgentReleased() {
        lastAgentActionAtMs = 0L;
        ui.post(() -> {
            refreshBall();
            for (PreviewWindow p : previews.values()) p.refreshChrome();
        });
    }

    /** Main-screen screenshots must not contain the ball or preview. */
    void suppressForScreenshot(boolean suppress) {
        suppressedForScreenshot = suppress;
        ui.post(() -> {
            if (ballView != null) ballView.setVisibility(suppress ? View.INVISIBLE : View.VISIBLE);
            for (PreviewWindow p : previews.values()) p.setSuppressed(suppress);
        });
    }

    /** Icon files changed (settings pick or agent upload): reload at once. */
    void reloadIcon() {
        shownIconKey = "";
        ui.post(this::refreshBall);
    }

    /** Ball prefs flipped in settings: show/hide and gaze on/off at once. */
    void applyBallPrefs() {
        ui.post(() -> {
            refreshBall();
            manageBallFreeMove();
            manageTouchGaze();
        });
    }

    /**
     * Free-move edge detection, same pattern as the gaze pref: turning
     * it off snaps the ball to the nearest edge at once (visible state,
     * no waiting for the next drag); turning it on leaves it in place.
     * Snapping also runs while the ball is hidden so it never reappears
     * mid-screen in snap mode.
     */
    private void manageBallFreeMove() {
        boolean freeMove = Prefs.ballFreeMove(service);
        if (freeMove == lastFreeMoveEnabled) return;
        lastFreeMoveEnabled = freeMove;
        if (!freeMove && ballLp != null) snapBallToEdge();
    }

    /** Release/cancel settle: free move clamps on screen, else snap. */
    private void settleBall() {
        if (Prefs.ballFreeMove(service)) clampBallOnScreen();
        else snapBallToEdge();
    }

    /** Nearest edge, y kept clear of the status/nav bars; persists. */
    private void snapBallToEdge() {
        DisplayMetrics dm = service.getResources().getDisplayMetrics();
        ballLp.x = ballLp.x + ballLp.width / 2 < dm.widthPixels / 2
                ? dp(8) : dm.widthPixels - ballLp.width - dp(8);
        ballLp.y = Math.max(dp(40), Math.min(ballLp.y,
                dm.heightPixels - ballLp.height - dp(40)));
        updateBallLayout();
        Prefs.setBallPosition(service, ballLp.x, ballLp.y);
    }

    /** Whole ball back on screen with an 8dp margin; persists. */
    private void clampBallOnScreen() {
        DisplayMetrics dm = service.getResources().getDisplayMetrics();
        ballLp.x = Math.max(dp(8), Math.min(ballLp.x,
                dm.widthPixels - ballLp.width - dp(8)));
        ballLp.y = Math.max(dp(8), Math.min(ballLp.y,
                dm.heightPixels - ballLp.height - dp(8)));
        updateBallLayout();
        Prefs.setBallPosition(service, ballLp.x, ballLp.y);
    }

    private void updateBallLayout() {
        if (!ballShown || ballView == null) return;
        try {
            wm.updateViewLayout(ballView, ballLp);
        } catch (Exception ignored) {
        }
    }

    private void tick() {
        if (destroyed) return;
        try {
            refreshBall();
            manageBallFreeMove();
            maybeSampleBackground();
            manageTouchGaze();
            for (PreviewWindow p : previews.values()) p.pollIfDue();
        } catch (Throwable t) {
            // An uncaught main-thread exception kills the whole bridge
            // process; a floating-UI glitch must not.
            Log.e(TAG, "floating tick failed", t);
        } finally {
            if (!destroyed) ui.postDelayed(this::tick, 700);
        }
    }

    /**
     * Keeps the evdev touch stream running exactly while it can be seen
     * and is allowed: ball shown with the built-in face, tier 2/3 with
     * Shizuku granted, screen interactive, and no sensitive app in front
     * (there the stream is stopped outright, not merely ignored).
     * Checked on the 700 ms tick; a dead stream retries with a pause so
     * a missing device node cannot spin.
     */
    private void manageTouchGaze() {
        try {
            displayRotation = wm.getDefaultDisplay().getRotation();
        } catch (Exception ignored) {
        }
        boolean gazeEnabled = Prefs.ballGazeEnabled(service);
        if (gazeEnabled != lastGazeEnabled) {
            lastGazeEnabled = gazeEnabled;
            // Release once on the off edge; releaseTouchGaze is not
            // idempotent across ticks (it pushes the return window out).
            if (!gazeEnabled && ballFace != null) ballFace.releaseTouchGaze();
        }
        boolean faceShown = ballShown && ballFace != null
                && ballFace.getVisibility() == View.VISIBLE
                && !suppressedForScreenshot;
        boolean wanted = gazeEnabled && faceShown
                && Prefs.permissionTier(service) >= 2
                && ShizukuShell.binderAlive()
                && ShizukuShell.permissionGranted()
                && !SensitiveApps.isSensitive(PhoneAccessibilityService.lastPackage)
                && screenInteractive();
        if (!wanted) {
            if (gazeTracker != null && gazeTracker.isRunning()) {
                gazeTracker.stop();
                if (ballFace != null) ballFace.releaseTouchGaze();
            }
            return;
        }
        if (gazeTracker == null) {
            gazeTracker = new TouchGazeTracker(service, new TouchGazeTracker.Listener() {
                @Override
                public void onTouch(float nx, float ny) {
                    onPanelTouch(nx, ny);
                }

                @Override
                public void onRelease() {
                    ui.post(() -> {
                        if (ballFace != null) ballFace.releaseTouchGaze();
                    });
                }
            });
        }
        if (!gazeTracker.isRunning()
                && System.currentTimeMillis() >= gazeRetryAt) {
            gazeRetryAt = System.currentTimeMillis() + 15_000;
            gazeTracker.start();
        }
    }

    private boolean screenInteractive() {
        try {
            PowerManager pm = (PowerManager) service.getSystemService(Context.POWER_SERVICE);
            return pm == null || pm.isInteractive();
        } catch (Exception e) {
            return true;
        }
    }

    /** Finger position from evdev, panel-normalized; runs off the UI thread. */
    private void onPanelTouch(float nx, float ny) {
        // Panel -> display orientation. ROTATION_90 is the device turned
        // counter-clockwise from natural, ROTATION_270 clockwise.
        float dx, dy;
        switch (displayRotation) {
            case Surface.ROTATION_90:
                dx = ny;
                dy = 1f - nx;
                break;
            case Surface.ROTATION_180:
                dx = 1f - nx;
                dy = 1f - ny;
                break;
            case Surface.ROTATION_270:
                dx = 1f - ny;
                dy = nx;
                break;
            default:
                dx = nx;
                dy = ny;
                break;
        }
        DisplayMetrics dm = new DisplayMetrics();
        try {
            wm.getDefaultDisplay().getRealMetrics(dm);
        } catch (Exception e) {
            return;
        }
        queueGaze(dx * dm.widthPixels, dy * dm.heightPixels,
                dm.widthPixels, dm.heightPixels, true);
    }

    /**
     * Tier-1 fallback: an accessibility click/focus/scroll event's node
     * centre, in display pixels. Only used while the evdev stream is not
     * running, so the two sources never fight.
     */
    void onAccessibilityTouchPoint(float xPx, float yPx) {
        if (!Prefs.ballGazeEnabled(service)) return;
        // Only a stream that is actually emitting wins; a silent one
        // (wrong node / no permission) must not kill the fallback.
        if (gazeTracker != null && gazeTracker.isEmitting()) return;
        DisplayMetrics dm = service.getResources().getDisplayMetrics();
        queueGaze(xPx, yPx, dm.widthPixels, dm.heightPixels, false);
    }

    void onTouchInteractionEnd() {
        if (gazeTracker != null && gazeTracker.isEmitting()) return;
        ui.post(() -> {
            if (ballFace != null) ballFace.releaseTouchGaze();
        });
    }

    /** Direction from ball centre to the point, soft-clamped to -1..1. */
    private void queueGaze(float xPx, float yPx, int screenW, int screenH, boolean held) {
        if (ballLp == null || screenW <= 0 || screenH <= 0) return;
        float cx = ballLp.x + ballLp.width / 2f;
        float cy = ballLp.y + ballLp.height / 2f;
        // tanh falloff: a finger near the ball barely deflects the eyes,
        // one across the screen deflects them fully, with no hard edge.
        pendingGazeX = (float) Math.tanh((xPx - cx) / (screenW * 0.30f));
        pendingGazeY = (float) Math.tanh((yPx - cy) / (screenH * 0.30f)) * 0.9f;
        pendingGazeHeld = held;
        if (gazePostQueued.compareAndSet(false, true)) {
            ui.post(() -> {
                gazePostQueued.set(false);
                if (ballFace != null) {
                    ballFace.lookAt(pendingGazeX, pendingGazeY, pendingGazeHeld);
                }
            });
        }
    }

    /**
     * Samples the background around the ball at most every 12 s, or once
     * shortly after a drag settles at a new spot. Never while suppressed
     * for a screenshot; the service refuses while a protected app is on
     * screen, in which case the previous contrast choice is kept.
     */
    private void maybeSampleBackground() {
        if (!ballShown || ballLp == null || sampling || suppressedForScreenshot) return;
        long now = System.currentTimeMillis();
        boolean moved = Math.abs(ballLp.x - lastSampleX) > dp(24)
                || Math.abs(ballLp.y - lastSampleY) > dp(24);
        if (moved && ballSettledAt == 0) ballSettledAt = now;
        boolean due = now - lastSampleAt > 12_000
                || (moved && ballSettledAt != 0 && now - ballSettledAt > 900
                        && now - lastSampleAt > 2_000);
        if (!due) return;
        if (!(service instanceof PhoneAccessibilityService)) return;
        sampling = true;
        lastSampleAt = now;
        lastSampleX = ballLp.x;
        lastSampleY = ballLp.y;
        ballSettledAt = 0;
        final int l = ballLp.x, t = ballLp.y;
        final int r = l + ballLp.width, b = t + ballLp.height;
        bg.execute(() -> {
          try {
            int argb = ((PhoneAccessibilityService) service)
                    .sampleBackgroundAround(l, t, r, b);
            if (argb == 0) return; // refused/failed: keep previous choice
            double lum = luminance(argb);
            // Hysteresis band so mid-tone backgrounds do not flip-flop.
            if (lum < 0.32) bgDark = true;
            else if (lum > 0.55) bgDark = false;
            bgKnown = true;
            ui.post(this::refreshBall);
          } catch (Throwable err) {
            Log.e(TAG, "background sampling failed", err);
          } finally {
            sampling = false;
          }
        });
    }

    private static double luminance(int argb) {
        double r = ((argb >> 16) & 0xFF) / 255.0;
        double g = ((argb >> 8) & 0xFF) / 255.0;
        double b = (argb & 0xFF) / 255.0;
        return 0.2126 * r + 0.7152 * g + 0.0722 * b;
    }

    private boolean ballShouldShow() {
        if (!Prefs.ballEnabled(service)) return false;
        if (Prefs.ballAlwaysShow(service)) return true;
        if (VirtualDisplayClient.get().isAlive()) return true;
        return System.currentTimeMillis() - lastAgentActionAtMs < 15_000;
    }

    private void refreshBall() {
        try {
            refreshBallInner();
        } catch (Throwable t) {
            Log.e(TAG, "refreshBall failed", t);
        }
    }

    private void refreshBallInner() {
        if (destroyed) return;
        if (!ballShouldShow()) {
            hideBall();
            return;
        }
        ensureBall();
        if (!ballShown) {
            try {
                wm.addView(ballView, ballLp);
                ballShown = true;
            } catch (Exception e) {
                return;
            }
        }
        int size = dp(Prefs.ballSizeDp(service));
        if (ballLp.width != size) {
            ballLp.width = size;
            ballLp.height = size;
            try {
                wm.updateViewLayout(ballView, ballLp);
            } catch (Exception ignored) {
            }
        }
        ballView.setAlpha(Prefs.ballAlphaPercent(service) / 100f);
        ballView.setVisibility(suppressedForScreenshot ? View.INVISIBLE : View.VISIBLE);
        // No status ring or contrast outline: the ball body inverts
        // against the sampled background itself. State is carried by
        // the ball (expression/motion/dimming); only the small red
        // dot in full-approval mode remains.
        ballDot.setFullMode(
                Prefs.APPROVAL_FULL.equals(Prefs.approvalMode(service)));
        int expr = expressionState();
        if (ballIcon != null) {
            boolean dimmed = expr == ExpressionBallView.STATE_PAUSED
                    || expr == ExpressionBallView.STATE_DEAD;
            if (dimmed) {
                ballIcon.setColorFilter(0xFF808080,
                        android.graphics.PorterDuff.Mode.MULTIPLY);
            } else {
                ballIcon.clearColorFilter();
            }
        }
        if (ballFace != null) {
            int userColor = Prefs.ballColor(service);
            // Dark background -> light body with dark eyes; light
            // background -> the user's colour (darkened if it is itself
            // pale) with light eyes. Before the first sample the user's
            // colour stands.
            int body = userColor;
            int eyes = 0xFFFFFDF7;
            if (bgKnown && bgDark) {
                body = 0xFFF5F2EA;
                eyes = 0xFF14161A;
            } else if (bgKnown && luminance(userColor) > 0.55) {
                body = 0xFF14161A;
            }
            ballFace.setExpression(expressionState(),
                    Prefs.ballShape(service), body, eyes);
        }
        loadIconIfNeeded();
    }

    /** Expression for the built-in ball, in priority order. */
    private int expressionState() {
        if (ApprovalGate.get().hasPending()) return ExpressionBallView.STATE_APPROVAL;
        if (Prefs.isPaused(service)) return ExpressionBallView.STATE_PAUSED;
        VirtualDisplayClient client = VirtualDisplayClient.get();
        if (!client.isAlive() && client.wasDisplayRunning()) {
            return ExpressionBallView.STATE_DEAD;
        }
        if (System.currentTimeMillis() - lastAgentActionAtMs < 15_000) {
            return ExpressionBallView.STATE_WORKING;
        }
        return ExpressionBallView.STATE_IDLE;
    }


    private void ensureBall() {
        if (ballView != null) return;
        ballView = new FrameLayout(service);
        ballView.setContentDescription(service.getString(R.string.ball_desc));
        // No background: a transparent icon must show through, not sit on a
        // coloured disc. Only the full-approval red dot (added last) sits
        // outside the icon/face; there is no status ring or outline.
        int ballSize = dp(Prefs.ballSizeDp(service));
        int inset = Math.max(2, Math.round(ballSize * 0.03f));
        ballIcon = new ImageView(service);
        ballIcon.setScaleType(ImageView.ScaleType.CENTER_CROP);
        ballIcon.setClipToOutline(true);
        ballIcon.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setOval(0, 0, view.getWidth(), view.getHeight());
            }
        });
        FrameLayout.LayoutParams iconLp = new FrameLayout.LayoutParams(-1, -1);
        iconLp.setMargins(inset, inset, inset, inset);
        ballView.addView(ballIcon, iconLp);
        ballFace = new ExpressionBallView(service);
        FrameLayout.LayoutParams faceLp = new FrameLayout.LayoutParams(-1, -1);
        faceLp.setMargins(inset, inset, inset, inset);
        ballView.addView(ballFace, faceLp);
        ballDot = new FullModeDotView(service);
        ballView.addView(ballDot, new FrameLayout.LayoutParams(-1, -1));
        ballLp = overlayParams(ballSize, ballSize);
        ballLp.gravity = Gravity.TOP | Gravity.START;
        ballLp.x = dp(12);
        ballLp.y = dp(220);
        int[] saved = Prefs.ballPosition(service);
        if (saved != null) {
            ballLp.x = saved[0];
            ballLp.y = saved[1];
            // Screen may have changed since the save (rotation, new
            // display): settle back on screen in the current mode, so
            // a mid-screen free-move spot also re-snaps if free move
            // was turned off while the service was down.
            settleBall();
        }
        ballView.setOnTouchListener(new BallTouch());
    }

    private void hideBall() {
        if (ballShown && ballView != null) {
            try {
                wm.removeView(ballView);
            } catch (Exception ignored) {
            }
            ballShown = false;
        }
    }

    private WindowManager.LayoutParams overlayParams(int w, int h) {
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                w, h,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.setTitle(AgentOverlay.WINDOW_TITLE);
        return lp;
    }

    /**
     * Tap counting in a 450 ms window (UI spec §5): single tap toggles
     * pause (delayed until the window closes so a second/third tap can
     * still claim the gesture), double tap opens the preview, triple tap
     * is the emergency stop (fires at once, no window wait). Drag moves
     * the ball and cancels any pending tap sequence; release settles
     * (snap to edge, or stay put clamped on screen in free-move mode).
     * Extra pointers after the first are ignored.
     */
    private final class BallTouch implements View.OnTouchListener {
        private static final long TAP_WINDOW_MS = 450;
        private float downX, downY;
        private int startX, startY;
        private long downAt;
        private boolean dragging;
        private int tapCount;
        private final Runnable resolveTaps = () -> {
            int taps = tapCount;
            tapCount = 0;
            if (taps == 1) {
                DostHost.setPaused(service, !Prefs.isPaused(service));
                refreshBall();
            } else if (taps == 2) {
                togglePreview();
                refreshBall();
            }
            // 3+ never reaches here: triple tap fires on the third tap.
        };

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getRawX();
                    downY = e.getRawY();
                    startX = ballLp.x;
                    startY = ballLp.y;
                    downAt = System.currentTimeMillis();
                    dragging = false;
                    return true;
                case MotionEvent.ACTION_POINTER_DOWN:
                case MotionEvent.ACTION_POINTER_UP:
                    // One finger drives the ball; later pointers are noise.
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = e.getRawX() - downX;
                    float dy = e.getRawY() - downY;
                    if (Math.abs(dx) + Math.abs(dy) > dp(10) && !dragging) {
                        dragging = true;
                        // A drag claims the gesture: a pending single-tap
                        // pause must not fire mid-drag.
                        tapCount = 0;
                        ui.removeCallbacks(resolveTaps);
                    }
                    // The ball follows the finger from the first move, as
                    // before; the threshold only decides tap vs drag.
                    ballLp.x = startX + (int) dx;
                    ballLp.y = startY + (int) dy;
                    try {
                        wm.updateViewLayout(ballView, ballLp);
                    } catch (Exception ignored) {
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP: {
                    float moved = Math.abs(e.getRawX() - downX) + Math.abs(e.getRawY() - downY);
                    boolean tap = !dragging && moved < dp(10)
                            && System.currentTimeMillis() - downAt < 550;
                    if (tap) {
                        tapCount++;
                        ui.removeCallbacks(resolveTaps);
                        if (tapCount >= 3) {
                            tapCount = 0;
                            DostHost.emergencyStop(service);
                            refreshBall();
                        } else {
                            ui.postDelayed(resolveTaps, TAP_WINDOW_MS);
                        }
                    } else if (dragging) {
                        settleBall();
                    }
                    dragging = false;
                    return true;
                }
                case MotionEvent.ACTION_CANCEL:
                    // System took the gesture away: drop the sequence
                    // rather than firing a pause the user never finished.
                    // A drag in progress still settles so the ball is
                    // never left off screen.
                    if (dragging) settleBall();
                    tapCount = 0;
                    ui.removeCallbacks(resolveTaps);
                    dragging = false;
                    return true;
                default:
                    return false;
            }
        }
    }

    private int currentDisplayId() {
        return VirtualDisplayClient.get().displayId();
    }

    void openPreview(int displayId) {
        PreviewWindow p = previews.computeIfAbsent(displayId, id -> new PreviewWindow(id));
        p.show();
    }

    /**
     * Double-tap toggles the preview mini-window. With no virtual display
     * running it does nothing at all — no empty window, no placeholder.
     */
    private void togglePreview() {
        VirtualDisplayClient client = VirtualDisplayClient.get();
        PreviewWindow p = previews.get(currentDisplayId());
        if (p != null && p.isShown()) {
            p.hide();
            return;
        }
        if (!client.isAlive() || !client.wasDisplayRunning()) return;
        openPreview(currentDisplayId());
    }

    // ------------------------------------------------------------------ icon

    static File iconFile(Context ctx, String state) {
        File dir = new File(ctx.getFilesDir(), BALL_DIR);
        for (String ext : new String[] {"gif", "webp", "png", "jpg"}) {
            File f = new File(dir, state + "." + ext);
            if (f.isFile()) return f;
        }
        return null;
    }

    private void loadIconIfNeeded() {
        boolean working = System.currentTimeMillis() - lastAgentActionAtMs < 15_000
                && !Prefs.isPaused(service);
        String[] chain = working
                ? new String[] {"working", "default", "idle"}
                : new String[] {"idle", "default"};
        File file = null;
        String state = "";
        // Fallback layers: (0) Settings-picked icon wins over everything;
        // (1) agent per-state art; (2) one agent default image for all
        // states (ball motion/dimming carries the state); (3) neutral built-in.
        if (Prefs.ballIconManual(service) && !Prefs.ballIconName(service).isEmpty()) {
            File manual = new File(new File(service.getFilesDir(), BALL_DIR),
                    Prefs.ballIconName(service));
            if (manual.isFile()) {
                file = manual;
                state = "manual";
            }
        }
        for (String s : file == null ? chain : new String[0]) {
            file = iconFile(service, s);
            if (file != null) {
                state = s;
                break;
            }
        }
        String key = file == null ? "none" : state + ":" + file.lastModified() + ":" + file.length();
        // Fallback layer 3 is the built-in expression ball, not a static dot.
        if (ballFace != null) {
            ballFace.setVisibility(file == null ? View.VISIBLE : View.GONE);
        }
        ballIcon.setVisibility(file == null ? View.GONE : View.VISIBLE);
        if (key.equals(shownIconKey)) return;
        shownIconKey = key;
        if (file == null) {
            return;
        }
        try {
            Drawable d = null;
            if (Build.VERSION.SDK_INT >= 28) {
                d = ImageDecoder.decodeDrawable(
                        ImageDecoder.createSource(file),
                        (decoder, info, source) -> decoder.setAllocator(
                                ImageDecoder.ALLOCATOR_SOFTWARE));
            }
            if (d == null) {
                Bitmap bmp = BitmapFactory.decodeFile(file.getAbsolutePath());
                if (bmp != null) ballIcon.setImageBitmap(bmp);
                return;
            }
            ballIcon.setImageDrawable(d);
            if (d instanceof AnimatedImageDrawable) {
                ((AnimatedImageDrawable) d).setRepeatCount(AnimatedImageDrawable.REPEAT_INFINITE);
                ((AnimatedImageDrawable) d).start();
            }
        } catch (Exception e) {
            if (ballFace != null) ballFace.setVisibility(View.VISIBLE);
            ballIcon.setVisibility(View.GONE);
        }
    }

    /**
     * Built-in expression ball (fallback layer 3). Geometry data (25
     * expressions x two 48-point eye rings, 18 body shapes, state
     * expression pools and blink cadences, sphere projection) converted
     * from nasawz/GrokBot (grokbot_widget, BSD-3-Clause; see
     * GrokBotData.java for the notice). Rendering here is original Java
     * Canvas code: dark/flat single-colour silhouette, light capsule eyes
     * clipped by the body, expression morph by ring interpolation.
     * Shape and colour remain user settings.
     */
    static final class ExpressionBallView extends View {
        static final int STATE_IDLE = 0;
        static final int STATE_WORKING = 1;
        static final int STATE_APPROVAL = 2;
        static final int STATE_PAUSED = 3;
        static final int STATE_DEAD = 4;

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path path = new android.graphics.Path();
        private final android.graphics.RectF rect = new android.graphics.RectF();
        /** Current (morphing) eye rings, viewbox coordinates. */
        private final float[][][] rings = new float[2][48][2];
        private int state = STATE_IDLE;
        private String shape = Prefs.BALL_SHAPE_ROUND;
        private int color = 0xFF0A0A0C;
        private int eyeColor = 0xFFFFFDF7;
        private int shownBody = 0xFF0A0A0C;
        private int shownEyes = 0xFFFFFDF7;
        private int expressionIndex;
        private float gazeX;
        private float gazeY;
        private float gazeTargetX;
        private float gazeTargetY;
        private long nextGazeAt;
        // Touch gaze overrides the idle wander: while the finger is down
        // (or briefly after a tap) the eyes track it; on release they
        // drift back to centre before the wander resumes.
        private float touchGazeX;
        private float touchGazeY;
        private boolean touchHeld;
        private long touchGazeUntil;
        private long touchReturnUntil;
        private long nextBlinkAt;
        private long blinkStartAt;
        private long lastFrameAt;
        /** Natural blink: ~105ms close, ~45ms hold, ~150ms open. */
        private static final long BLINK_MS = 300;
        private long nextExpressionAt;
        private boolean animating;
        private boolean ringsInit;

        ExpressionBallView(Context ctx) {
            super(ctx);
        }

        void setExpression(int newState, String newShape, int newColor, int newEyeColor) {
            if (state != newState) {
                state = newState;
                expressionIndex = 0;
                nextExpressionAt = 0;
                nextBlinkAt = 0;
            }
            shape = newShape;
            color = newColor;
            eyeColor = newEyeColor;
            invalidate();
            startAnim();
        }

        private void startAnim() {
            if (animating) return;
            animating = true;
            postDelayed(frame, 50);
        }

        /** Eyes toward the finger. {@code held} = finger still down. */
        void lookAt(float gx, float gy, boolean held) {
            touchGazeX = clamp(gx, -1f, 1f);
            touchGazeY = clamp(gy, -1f, 1f);
            touchHeld = held;
            long now = System.currentTimeMillis();
            // A tap (not held) still gets a beat of looking at it.
            touchGazeUntil = now + (held ? 1200 : 900);
            touchReturnUntil = touchGazeUntil + 1200;
            startAnim();
        }

        void releaseTouchGaze() {
            if (!touchHeld && touchGazeUntil == 0) return;
            touchHeld = false;
            long now = System.currentTimeMillis();
            // Linger a moment where the finger was, then drift home.
            touchGazeUntil = Math.min(touchGazeUntil, now + 250);
            touchReturnUntil = now + 1600;
            startAnim();
        }

        private long cadence(long min, long max) {
            return min + (long) (Math.random() * Math.max(1, max - min));
        }

        private final Runnable frame = new Runnable() {
            @Override
            public void run() {
              try {
                runFrame();
              } catch (Throwable t) {
                Log.e(TAG, "expression ball frame failed", t);
                animating = false;
              }
            }
            private void runFrame() {
                if (getVisibility() != VISIBLE || !isShown()) {
                    animating = false;
                    return;
                }
                long now = System.currentTimeMillis();
                long[] cad = GrokBotData.STATE_CADENCE_MS[state];
                if (now >= nextExpressionAt) {
                    nextExpressionAt = now + cadence(cad[0], cad[1]);
                    int[] pool = GrokBotData.STATE_EXPRESSIONS[state];
                    expressionIndex = pool[(int) (Math.random() * pool.length)];
                }
                if (cad[3] > 0 && now >= nextBlinkAt) {
                    blinkStartAt = now;
                    nextBlinkAt = now + cadence(cad[2], cad[3]);
                }
                boolean touchActive = (touchHeld || now < touchGazeUntil)
                        && (state == STATE_IDLE || state == STATE_WORKING);
                boolean returning = !touchActive && now < touchReturnUntil;
                if (touchActive) {
                    gazeTargetX = touchGazeX;
                    gazeTargetY = touchGazeY;
                    nextGazeAt = Math.max(nextGazeAt, touchReturnUntil + 400);
                } else if (returning || state != STATE_IDLE) {
                    // Drift home after the finger lifts; also clears any
                    // stale idle offset when work/pause/approval starts.
                    gazeTargetX = 0f;
                    gazeTargetY = 0f;
                } else if (now >= nextGazeAt) {
                    nextGazeAt = now + 1400 + (long) (Math.random() * 1800);
                    gazeTargetX = (float) (Math.random() * 2 - 1);
                    gazeTargetY = (float) (Math.random() * 1.2 - 0.6);
                }
                // Frame-rate independent smoothing (16ms frames while
                // blinking, 50ms otherwise): scale factors by elapsed time.
                float dt = lastFrameAt == 0 ? 50f
                        : Math.max(8f, Math.min(100f, now - lastFrameAt));
                lastFrameAt = now;
                // Track the finger eagerly, wander lazily, return slowly.
                float gazeBase = touchActive ? 0.38f : returning ? 0.07f : 0.18f;
                float gazeK = 1f - (float) Math.pow(1f - gazeBase, dt / 50f);
                float morphK = 1f - (float) Math.pow(1f - 0.22f, dt / 50f);
                float colorK = 1f - (float) Math.pow(1f - 0.16f, dt / 50f);
                gazeX += (gazeTargetX - gazeX) * gazeK;
                gazeY += (gazeTargetY - gazeY) * gazeK;
                // Damped-spring-like morph toward the target expression.
                float[][][] target = GrokBotData.PARALLEL_EXPRESSIONS[expressionIndex];
                if (!ringsInit) {
                    for (int e = 0; e < 2; e++)
                        for (int i = 0; i < 48; i++) {
                            rings[e][i][0] = target[e][i][0];
                            rings[e][i][1] = target[e][i][1];
                        }
                    ringsInit = true;
                } else {
                    for (int e = 0; e < 2; e++)
                        for (int i = 0; i < 48; i++) {
                            rings[e][i][0] += (target[e][i][0] - rings[e][i][0]) * morphK;
                            rings[e][i][1] += (target[e][i][1] - rings[e][i][1]) * morphK;
                        }
                }
                shownBody = lerpColor(shownBody, color, colorK);
                shownEyes = lerpColor(shownEyes, eyeColor, colorK);
                invalidate();
                // 60fps through the blink and while tracking a finger so
                // the motion is smooth; 20fps is plenty otherwise.
                boolean blinking = blinkStartAt != 0 && now - blinkStartAt < BLINK_MS;
                boolean gazeMoving = touchActive
                        || (returning && (Math.abs(gazeX) > 0.02f
                                || Math.abs(gazeY) > 0.02f));
                postDelayed(this, blinking || gazeMoving ? 16 : 50);
            }
        };

        @Override
        protected void onVisibilityChanged(View changed, int visibility) {
            super.onVisibilityChanged(changed, visibility);
            if (visibility == VISIBLE) startAnim();
        }

        /**
         * Eyelid openness 1 (open) to 0.06 (closed) over BLINK_MS:
         * smoothstep close over the first 35%, brief hold, slower
         * smoothstep open over the last 50% — the asymmetry and easing
         * are what make it read as a blink instead of a flicker.
         */
        private float blinkOpenness(long now) {
            if (blinkStartAt == 0) return 1f;
            long age = now - blinkStartAt;
            if (age < 0 || age >= BLINK_MS) return 1f;
            float t = age / (float) BLINK_MS;
            float closed;
            if (t < 0.35f) {
                closed = smoothstep(t / 0.35f);
            } else if (t < 0.5f) {
                closed = 1f;
            } else {
                closed = 1f - smoothstep((t - 0.5f) / 0.5f);
            }
            return 1f - closed * 0.94f;
        }

        private static float smoothstep(float x) {
            x = clamp(x, 0f, 1f);
            return x * x * (3f - 2f * x);
        }

        /**
         * Picker shape -> GrokBotData row (face offset/scales/aspect).
         * Order in SHAPES: blob, pebble, bean, egg, squircle, tablet,
         * capsule, cylinder, hex, gem, crystal, wedge, shield, dome,
         * arch, cloud, teardrop, leaf.
         */
        private int shapeIndex() {
            switch (shape == null ? "" : shape) {
                case Prefs.BALL_SHAPE_FLAT: return 13;          // dome
                case Prefs.BALL_SHAPE_ROUNDED_SQUARE: return GrokBotData.SHAPE_SQUIRCLE;
                case Prefs.BALL_SHAPE_CAPSULE: return 6;        // capsule
                case Prefs.BALL_SHAPE_TRIANGLE: return 11;      // wedge
                case Prefs.BALL_SHAPE_HEXAGON: return 8;        // hex
                case Prefs.BALL_SHAPE_CLOUD: return 15;         // cloud
                case Prefs.BALL_SHAPE_TEARDROP: return 16;      // teardrop
                default: return GrokBotData.SHAPE_BLOB;         // circle
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int saveCount = canvas.getSaveCount();
            try {
                drawBall(canvas);
            } catch (Throwable t) {
                Log.e(TAG, "expression ball draw failed", t);
            } finally {
                canvas.restoreToCount(saveCount);
            }
        }

        private void drawBall(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            if (w == 0 || h == 0 || !ringsInit) return;
            long now = System.currentTimeMillis();
            float side = Math.min(w, h);
            canvas.save();
            canvas.translate((w - side) / 2, (h - side) / 2);
            float scale = side / GrokBotData.VIEWBOX;
            canvas.scale(scale, scale);
            canvas.translate(GrokBotData.VIEWBOX_INSET, GrokBotData.VIEWBOX_INSET);
            if (state == STATE_APPROVAL) {
                float phase = (now % 700) / 700f;
                canvas.translate(0, -(float) Math.sin(phase * Math.PI) * 10f);
            }
            int body = shownBody;
            if (state == STATE_PAUSED) body = dim(body, 0.55f);
            if (state == STATE_DEAD) body = dim(body, 0.7f);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(body);

            float fc = GrokBotData.FACE_CENTER;

            int si = shapeIndex();
            float[] sh = GrokBotData.SHAPES[si];
            bodyPath(si, sh);
            float turn = (state == STATE_IDLE || state == STATE_WORKING)
                    ? gazeX * 0.5f : 0f;
            float bodyScale = sh[5] > 0 ? Math.max((float) Math.cos(turn), 0.55f) : 1f;
            canvas.save();
            canvas.translate(fc, fc);
            canvas.scale(bodyScale, 1);
            canvas.translate(-fc, -fc);
            canvas.drawPath(path, paint);
            canvas.clipPath(path);
            canvas.translate(fc, fc);
            canvas.scale(1 / bodyScale, 1);
            canvas.translate(-fc, -fc);

            float originX = fc + sh[0];
            float originY = fc + sh[1];
            float radius = 105f * Math.min(sh[2], sh[3]);
            float gazeDx = clamp(gazeX, -1, 1) * 13.2f;
            float gazeDy = clamp(gazeY, -1, 1) * 8.4f;
            float blinkScale = blinkOpenness(now);
            paint.setColor(shownEyes);
            for (int e = 0; e < 2; e++) {
                // Face correction, then sphere projection (geometry.dart).
                float[][] corrected = new float[48][2];
                float cxSum = 0, cySum = 0;
                for (int i = 0; i < 48; i++) {
                    corrected[i][0] = originX + (rings[e][i][0] - fc) * sh[2];
                    corrected[i][1] = originY + (rings[e][i][1] - fc) * sh[3];
                    cxSum += corrected[i][0];
                    cySum += corrected[i][1];
                }
                float cenX = cxSum / 48f;
                float cenY = cySum / 48f;
                float baseLon = (float) Math.asin(
                        clamp((cenX - originX) / Math.max(radius, 1f), -1, 1));
                float lon = baseLon + turn;
                float depth = (float) Math.cos(lon);
                if (depth <= 0.02f) continue;
                float perspective = Math.max(depth, 0.02f)
                        / Math.max((float) Math.cos(baseLon), 0.02f);
                float projX = originX + radius * (float) Math.sin(lon) + gazeDx;
                float projY = cenY + gazeDy;
                float scaleX = clamp(perspective * sh[4], 0.02f, 2.4f);
                float scaleY = clamp(sh[4], 0.02f, 2.4f);
                // Blink on the sphere, not in screen space: lift each
                // ring point onto the ball, compress its tangent-plane
                // coordinate perpendicular to the eye's long axis toward
                // the great circle through the eye centre, then project
                // back. The closed eye is therefore a curved arc that
                // follows the ball (and the capsule's tilt) instead of
                // a flat horizontal slit from a screen-space scaleY.
                // Openness 1 reproduces the open ring exactly.
                float sxx = 0, syy = 0, sxy = 0;
                for (int i = 0; i < 48; i++) {
                    float dx = corrected[i][0] - cenX;
                    float dy = corrected[i][1] - cenY;
                    sxx += dx * dx;
                    syy += dy * dy;
                    sxy += dx * dy;
                }
                float disc = (float) Math.sqrt(Math.max(0f,
                        (sxx - syy) * (sxx - syy) / 4f + sxy * sxy));
                float lambdaMax = (sxx + syy) / 2f + disc;
                float lambdaMin = Math.max((sxx + syy) / 2f - disc, 0.0001f);
                float axisX = 1f, axisY = 0f;
                if (lambdaMax / lambdaMin >= 1.44f) {
                    float theta = 0.5f * (float) Math.atan2(2f * sxy, sxx - syy);
                    axisX = (float) Math.cos(theta);
                    axisY = (float) Math.sin(theta);
                }
                float invR = 1f / Math.max(radius, 1f);
                float pcx = (projX - originX) * invR;
                float pcy = (projY - originY) * invR;
                float pcz = (float) Math.sqrt(Math.max(0f, 1f - pcx * pcx - pcy * pcy));
                float pcNorm = (float) Math.sqrt(pcx * pcx + pcy * pcy + pcz * pcz);
                if (pcNorm < 0.0001f) { pcx = 0f; pcy = 0f; pcz = 1f; pcNorm = 1f; }
                pcx /= pcNorm; pcy /= pcNorm; pcz /= pcNorm;
                // Tangent basis at the eye centre: t along the long
                // axis, perp = centre x t across it.
                float axisDot = axisX * pcx + axisY * pcy;
                float tx = axisX - axisDot * pcx;
                float ty = axisY - axisDot * pcy;
                float tz = -axisDot * pcz;
                float tNorm = (float) Math.sqrt(tx * tx + ty * ty + tz * tz);
                if (tNorm < 0.0001f) { tx = 1f; ty = 0f; tz = 0f; tNorm = 1f; }
                tx /= tNorm; ty /= tNorm; tz /= tNorm;
                float qx = pcy * tz - pcz * ty;
                float qy = pcz * tx - pcx * tz;
                float qz = pcx * ty - pcy * tx;
                path.reset();
                for (int i = 0; i < 48; i++) {
                    float openX = projX + (corrected[i][0] - cenX) * scaleX;
                    float openY = projY + (corrected[i][1] - cenY) * scaleY;
                    float px = openX, py = openY;
                    if (blinkScale < 0.999f) {
                        float u = (openX - originX) * invR;
                        float v = (openY - originY) * invR;
                        float z = (float) Math.sqrt(Math.max(0f, 1f - u * u - v * v));
                        float n = (float) Math.sqrt(u * u + v * v + z * z);
                        if (n >= 0.0001f) {
                            u /= n; v /= n; z /= n;
                            float alpha = u * tx + v * ty + z * tz;
                            float beta = (u * qx + v * qy + z * qz) * blinkScale;
                            float gamma = u * pcx + v * pcy + z * pcz;
                            float sx = alpha * tx + beta * qx + gamma * pcx;
                            float sy = alpha * ty + beta * qy + gamma * pcy;
                            float sz = alpha * tz + beta * qz + gamma * pcz;
                            float sn = (float) Math.sqrt(sx * sx + sy * sy + sz * sz);
                            if (sn >= 0.0001f) {
                                px = originX + radius * sx / sn;
                                py = originY + radius * sy / sn;
                            }
                        }
                    }
                    if (i == 0) path.moveTo(px, py);
                    else path.lineTo(px, py);
                }
                path.close();
                canvas.drawPath(path, paint);
            }
            canvas.restore();
            canvas.restore();
        }

        /**
         * Body silhouette. Round family comes from the shape table (CSS
         * border-radius); triangle / hexagon / cloud / teardrop are true
         * paths (original geometry, same viewbox) so the picker shapes
         * read as themselves on screen, not as rounded rectangles.
         */
        private void bodyPath(int si, float[] sh) {
            float bw = 210f * sh[6];
            float bh = 210f * sh[7];
            float fc = GrokBotData.FACE_CENTER;
            float left = fc - bw / 2;
            float top = fc - bh / 2;
            path.reset();
            switch (shape == null ? "" : shape) {
                case Prefs.BALL_SHAPE_TRIANGLE: {
                    float r = 30f;
                    path.moveTo(fc, top + r * 0.4f);
                    path.quadTo(fc + r * 0.5f, top, fc + bw * 0.30f, top + bh * 0.52f);
                    path.lineTo(left + bw - r * 0.6f, top + bh - r);
                    path.quadTo(left + bw, top + bh, left + bw - r * 1.4f, top + bh);
                    path.lineTo(left + r * 1.4f, top + bh);
                    path.quadTo(left, top + bh, left + r * 0.6f, top + bh - r);
                    path.lineTo(fc - bw * 0.30f, top + bh * 0.52f);
                    path.quadTo(fc - r * 0.5f, top, fc, top + r * 0.4f);
                    path.close();
                    return;
                }
                case Prefs.BALL_SHAPE_HEXAGON: {
                    float rx = bw / 2, ry = bh / 2;
                    float[][] pts = new float[6][2];
                    for (int i = 0; i < 6; i++) {
                        double a = Math.PI / 3 * i - Math.PI / 2;
                        pts[i][0] = fc + rx * (float) Math.cos(a);
                        pts[i][1] = fc + ry * (float) Math.sin(a);
                    }
                    roundedPolygon(pts, 18f);
                    return;
                }
                case Prefs.BALL_SHAPE_CLOUD: {
                    float s = bw / 210f;
                    path.addCircle(fc - 54f * s, fc + 22f * s, 50f * s,
                            android.graphics.Path.Direction.CW);
                    path.addCircle(fc - 6f * s, fc - 26f * s, 62f * s,
                            android.graphics.Path.Direction.CW);
                    path.addCircle(fc + 56f * s, fc + 18f * s, 48f * s,
                            android.graphics.Path.Direction.CW);
                    rect.set(fc - 92f * s, fc + 6f * s, fc + 92f * s, fc + 72f * s);
                    path.addRoundRect(rect, 36f * s, 36f * s,
                            android.graphics.Path.Direction.CW);
                    return;
                }
                case Prefs.BALL_SHAPE_TEARDROP: {
                    path.moveTo(fc, top);
                    path.cubicTo(fc + bw * 0.16f, top + bh * 0.30f,
                            left + bw, fc + bh * 0.02f,
                            left + bw, fc + bh * 0.18f);
                    path.cubicTo(left + bw, top + bh, fc + bw * 0.22f, top + bh,
                            fc, top + bh);
                    path.cubicTo(fc - bw * 0.22f, top + bh, left, top + bh,
                            left, fc + bh * 0.18f);
                    path.cubicTo(left, fc + bh * 0.02f,
                            fc - bw * 0.16f, top + bh * 0.30f, fc, top);
                    path.close();
                    return;
                }
                default: {
                    float[] radii = parseRadius(GrokBotData.SHAPE_RADIUS[si], bw, bh);
                    rect.set(left, top, left + bw, top + bh);
                    path.addRoundRect(rect, radii, android.graphics.Path.Direction.CW);
                }
            }
        }

        /** Polygon with quad-rounded corners into {@link #path}. */
        private void roundedPolygon(float[][] pts, float corner) {
            int n = pts.length;
            for (int i = 0; i < n; i++) {
                float[] prev = pts[(i + n - 1) % n];
                float[] cur = pts[i];
                float[] next = pts[(i + 1) % n];
                float[] a = toward(cur, prev, corner);
                float[] b = toward(cur, next, corner);
                if (i == 0) path.moveTo(a[0], a[1]); else path.lineTo(a[0], a[1]);
                path.quadTo(cur[0], cur[1], b[0], b[1]);
            }
            path.close();
        }

        private static float[] toward(float[] from, float[] to, float dist) {
            float dx = to[0] - from[0], dy = to[1] - from[1];
            float len = (float) Math.hypot(dx, dy);
            if (len == 0) return from;
            float k = Math.min(dist, len / 2) / len;
            return new float[] {from[0] + dx * k, from[1] + dy * k};
        }

        /** CSS border-radius shorthand -> 8 radii (x,y per corner TL,TR,BR,BL). */
        private static float[] parseRadius(String css, float w, float h) {
            String[] parts = css.split("/");
            float[] horiz = expand(parts[0], w);
            float[] vert = expand(parts.length > 1 ? parts[1] : parts[0], h);
            float[] out = new float[8];
            for (int i = 0; i < 4; i++) {
                out[i * 2] = horiz[i];
                out[i * 2 + 1] = vert[i];
            }
            return out;
        }

        private static float[] expand(String tokens, float axis) {
            String[] t = tokens.trim().split("\\s+");
            float[] v = new float[t.length];
            for (int i = 0; i < t.length; i++) {
                String tok = t[i].trim();
                if (tok.endsWith("%")) {
                    v[i] = Float.parseFloat(tok.substring(0, tok.length() - 1))
                            / 100f * axis;
                } else {
                    v[i] = Float.parseFloat(tok);
                }
            }
            if (v.length == 1) return new float[] {v[0], v[0], v[0], v[0]};
            if (v.length == 2) return new float[] {v[0], v[1], v[0], v[1]};
            if (v.length == 3) return new float[] {v[0], v[1], v[2], v[1]};
            return v;
        }

        private static float clamp(float v, float lo, float hi) {
            return Math.max(lo, Math.min(hi, v));
        }

        private static int lerpColor(int from, int to, float t) {
            if (from == to) return to;
            int r = (int) (((from >> 16) & 0xFF)
                    + (((to >> 16) & 0xFF) - ((from >> 16) & 0xFF)) * t);
            int g = (int) (((from >> 8) & 0xFF)
                    + (((to >> 8) & 0xFF) - ((from >> 8) & 0xFF)) * t);
            int b = (int) ((from & 0xFF) + ((to & 0xFF) - (from & 0xFF)) * t);
            return 0xFF000000 | (r << 16) | (g << 8) | b;
        }

        private static int dim(int argb, float factor) {
            int r = (int) (((argb >> 16) & 0xFF) * factor);
            int g = (int) (((argb >> 8) & 0xFF) * factor);
            int b = (int) ((argb & 0xFF) * factor);
            return (argb & 0xFF000000) | (r << 16) | (g << 8) | b;
        }
    }

    /**
     * Full-approval red dot only (no status ring, no contrast outline:
     * the ball body inverts against the sampled background itself).
     * All other state is expressed by the ball itself.
     */
    private static final class FullModeDotView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean fullMode;

        FullModeDotView(Context ctx) {
            super(ctx);
        }

        void setFullMode(boolean fullMode) {
            if (this.fullMode != fullMode) {
                this.fullMode = fullMode;
                invalidate();
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
          try {
            if (!fullMode) return;
            float w = getWidth();
            paint.setStyle(Paint.Style.FILL);
            float r = Math.max(3f, w * 0.07f);
            float cx = w - r * 1.4f;
            float cy = r * 1.4f;
            paint.setColor(0xFFFFFFFF);
            canvas.drawCircle(cx, cy, r * 1.35f, paint);
            paint.setColor(0xFFF85149);
            canvas.drawCircle(cx, cy, r, paint);
          } catch (Throwable t) {
            Log.e(TAG, "ball dot draw failed", t);
          }
        }
    }

    // --------------------------------------------------------------- preview

    /**
     * MIUI-style mini window for one virtual display. Frames are the probe's
     * own screenshots polled in-app (never through MCP) at ~3 fps; touch on
     * the frame is mapped to display pixels and injected through the same
     * probe path agent clicks use, and forwarding pauses the agent first so
     * only one driver holds the display.
     */
    /**
     * Virtual-display preview as a plain mini-window: picture only, no
     * header, buttons or status chrome. Double-tap the ball toggles it,
     * long-press drags it, tap/swipe on the picture forwards to the
     * virtual display (pausing the agent first: one driver at a time).
     */
    final class PreviewWindow {
        private final int displayId;
        private FrameLayout root;
        private ImageView frame;
        private WindowManager.LayoutParams lp;
        private boolean shown;
        private long lastPollAt;
        private volatile boolean polling;
        private volatile int displayW = 1080;
        private volatile int displayH = 2376;
        private volatile String foregroundPkg = "";
        private volatile boolean previewBlocked;
        // One driver at a time: agent drives by default (marquee border,
        // user taps not forwarded); 接管 flips this, pauses the agent and
        // enables forwarding; 交回 hands it back.
        private volatile boolean userTakeover;
        private MarqueeView marquee;
        private TextView takeoverItem;
        private LinearLayout menu;
        private long lastVisibleCheckAt;
        private String lastFrameHash = "";
        private final Runnable pollLoop = () -> {
            if (!shown || destroyed) return;
            pollIfDue();
            refreshChrome();
            ui.postDelayed(this.pollLoop, 66);
        };

        PreviewWindow(int displayId) {
            this.displayId = displayId;
        }

        void show() {
            ui.post(() -> {
                ensure();
                if (!shown) {
                    try {
                        wm.addView(root, lp);
                        shown = true;
                    } catch (Exception ignored) {
                    }
                }
                root.setVisibility(suppressedForScreenshot ? View.INVISIBLE : View.VISIBLE);
                ui.removeCallbacks(pollLoop);
                ui.post(pollLoop);
            });
        }

        void hide() {
            ui.post(() -> {
                if (shown && root != null) {
                    try {
                        wm.removeView(root);
                    } catch (Exception ignored) {
                    }
                    shown = false;
                }
                ui.removeCallbacks(pollLoop);
            });
        }

        void setSuppressed(boolean suppress) {
            if (root != null) root.setVisibility(suppress ? View.INVISIBLE : View.VISIBLE);
        }

        boolean isShown() {
            return shown;
        }

        private void ensure() {
            if (root != null) return;
            root = new FrameLayout(service);
            // Borderless rounded picture: black backing, corners clipped.
            GradientDrawable backing = new GradientDrawable();
            backing.setColor(Color.BLACK);
            backing.setCornerRadius(dp(16));
            root.setBackground(backing);
            root.setClipToOutline(true);
            root.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(16));
                }
            });

            frame = new ImageView(service);
            frame.setScaleType(ImageView.ScaleType.CENTER_CROP);
            root.addView(frame, new FrameLayout.LayoutParams(-1, -1));
            frame.setOnTouchListener(new ForwardTouch());

            marquee = new MarqueeView(service);
            marquee.setVisibility(View.GONE);
            root.addView(marquee, new FrameLayout.LayoutParams(-1, -1));

            // Top-center three dots: the only chrome on the picture.
            TextView dots = new TextView(service);
            dots.setText("•••");
            dots.setTextColor(0xFFF1F3F5);
            dots.setTextSize(14);
            dots.setGravity(Gravity.CENTER);
            GradientDrawable pill = new GradientDrawable();
            pill.setColor(0x990B1220);
            pill.setCornerRadius(dp(12));
            dots.setBackground(pill);
            dots.setPadding(dp(10), dp(1), dp(10), dp(3));
            FrameLayout.LayoutParams dotsLp =
                    new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            dotsLp.topMargin = dp(6);
            root.addView(dots, dotsLp);
            dots.setOnClickListener(v -> toggleMenu());

            menu = new LinearLayout(service);
            menu.setOrientation(LinearLayout.VERTICAL);
            GradientDrawable menuBg = new GradientDrawable();
            menuBg.setColor(0xF21C2026);
            menuBg.setCornerRadius(dp(14));
            menu.setBackground(menuBg);
            menu.setPadding(dp(4), dp(4), dp(4), dp(4));
            menu.setVisibility(View.GONE);
            FrameLayout.LayoutParams menuLp =
                    new FrameLayout.LayoutParams(dp(128), -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            menuLp.topMargin = dp(34);
            root.addView(menu, menuLp);
            takeoverItem = menuItem("接管", v -> setTakeover(!userTakeover));
            menu.addView(takeoverItem);
            menu.addView(menuItem("最小化", v -> {
                menu.setVisibility(View.GONE);
                hide();
            }));
            menu.addView(menuItem("关闭", v -> {
                menu.setVisibility(View.GONE);
                hide();
                bg.execute(() -> {
                    try {
                        VirtualDisplayClient client = VirtualDisplayClient.get();
                        client.stop();
                        client.noteDisplayStopped();
                    } catch (Exception ignored) {
                    }
                });
            }));

            lp = overlayParams(dp(180), dp(396));
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.x = dp(16);
            lp.y = dp(120);
        }

        private TextView menuItem(String label, View.OnClickListener click) {
            TextView item = new TextView(service);
            item.setText(label);
            item.setTextColor(0xFFF1F3F5);
            item.setTextSize(15);
            item.setGravity(Gravity.CENTER);
            item.setPadding(dp(12), dp(10), dp(12), dp(10));
            item.setOnClickListener(click);
            return item;
        }

        private void toggleMenu() {
            if (menu == null) return;
            refreshChrome();
            menu.setVisibility(menu.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
        }

        /** 接管: user drives, agent pauses. 交回: agent resumes. */
        private void setTakeover(boolean takeover) {
            userTakeover = takeover;
            if (menu != null) menu.setVisibility(View.GONE);
            BridgeService.setPaused(service, takeover);
            refreshChrome();
        }

        /** Marquee + menu label follow who is driving, checked on the poll loop. */
        private void refreshChrome() {
            if (marquee == null) return;
            boolean agentDriving = shown && !userTakeover && !Prefs.isPaused(service)
                    && System.currentTimeMillis() - lastAgentActionAtMs < 15_000;
            marquee.setActive(agentDriving);
            if (takeoverItem != null) takeoverItem.setText(userTakeover ? "交回" : "接管");
        }

        /**
         * Pod-form marquee while the agent drives the virtual display: edge
         * glow (halo strokes falling off inward + core line on the outline)
         * with a brighter segment travelling clockwise at even arc-length
         * speed, and a status pill "<agent> 正在操控" at the bottom. The
         * name is the paired client's, never hardcoded.
         */
        private final class MarqueeView extends View {
            private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint labelFill = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint labelDot = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final android.graphics.Paint labelPaint =
                    new android.graphics.Paint(Paint.ANTI_ALIAS_FLAG);
            private final Path outline = new Path();
            private final Path segment = new Path();
            private final PathMeasure measure = new PathMeasure();
            private boolean active;
            private long startedAt;

            MarqueeView(Context ctx) {
                super(ctx);
                stroke.setStyle(Paint.Style.STROKE);
                stroke.setStrokeCap(Paint.Cap.ROUND);
                labelFill.setStyle(Paint.Style.FILL);
                labelFill.setColor(0xE60B1220);
                labelDot.setStyle(Paint.Style.FILL);
                labelDot.setColor(0xFF5AB0FF);
                labelPaint.setColor(0xFFF3F7FF);
                labelPaint.setTextSize(dp(11));
                labelPaint.setTypeface(android.graphics.Typeface.create(
                        "sans-serif-medium", android.graphics.Typeface.NORMAL));
            }

            void setActive(boolean on) {
                if (active == on) return;
                active = on;
                setVisibility(on ? View.VISIBLE : View.GONE);
                if (on) {
                    startedAt = System.currentTimeMillis();
                    postInvalidate();
                }
            }

            @Override
            protected void onDraw(Canvas canvas) {
                if (!active) return;
                float w = getWidth(), h = getHeight();
                float inset = dp(2);
                outline.reset();
                outline.addRoundRect(new RectF(inset, inset, w - inset, h - inset),
                        dp(15), dp(15), Path.Direction.CW);
                // Halo falling off inward, then the core line (Pod values).
                float[][] halo = {{18f, 0.09f}, {10f, 0.11f}, {5f, 0.12f}};
                for (float[] layer : halo) {
                    stroke.setStrokeWidth(dpf(layer[0]));
                    stroke.setColor(0xFF1F6FEB);
                    stroke.setAlpha((int) (255 * layer[1]));
                    canvas.drawPath(outline, stroke);
                }
                stroke.setStrokeWidth(dpf(2.75f));
                stroke.setColor(0xFF3888FF);
                stroke.setAlpha((int) (255 * 0.55f));
                canvas.drawPath(outline, stroke);
                // Travelling highlight: 15% of perimeter, one lap per 3.2s.
                measure.setPath(outline, false);
                float len = measure.getLength();
                float span = len * 0.15f;
                float head = ((System.currentTimeMillis() - startedAt) % 3200L) / 3200f * len;
                segment.reset();
                if (head - span >= 0) {
                    measure.getSegment(head - span, head, segment, true);
                } else {
                    measure.getSegment(len + head - span, len, segment, true);
                    measure.getSegment(0, head, segment, false);
                }
                stroke.setStrokeWidth(dp(10));
                stroke.setColor(0xFF2E90FF);
                stroke.setAlpha((int) (255 * 0.35f));
                canvas.drawPath(segment, stroke);
                stroke.setStrokeWidth(dpf(2.75f));
                stroke.setColor(0xFF80C7FF);
                stroke.setAlpha((int) (255 * 0.90f));
                canvas.drawPath(segment, stroke);
                drawLabel(canvas, w, h);
                postInvalidateDelayed(16);
            }

            private void drawLabel(Canvas canvas, float w, float h) {
                String name = GuardWiring.lastAgentName();
                if (name == null || name.isEmpty()) name = "Agent";
                String text = service.getString(R.string.overlay_controlling, name);
                float textW = labelPaint.measureText(text);
                float pillW = Math.min(w - dp(16), dp(12) + dp(6) + dp(6) + textW + dp(12));
                float pillH = dp(26);
                float left = (w - pillW) / 2f;
                float bottom = h - dp(10);
                canvas.drawRoundRect(new RectF(left, bottom - pillH, left + pillW, bottom),
                        pillH / 2f, pillH / 2f, labelFill);
                canvas.drawCircle(left + dp(12) + dp(3), bottom - pillH / 2f, dp(3), labelDot);
                android.graphics.Paint.FontMetrics fm = labelPaint.getFontMetrics();
                float baseline = bottom - pillH / 2f - (fm.ascent + fm.descent) / 2f;
                canvas.drawText(text, left + dp(12) + dp(6) + dp(6), baseline, labelPaint);
            }
        }

        /**
         * Picture touch: tap/swipe forwards to the virtual display (user
         * driving pauses the agent — one driver at a time); long-press
         * then drag moves the mini-window itself, like a normal small
         * window. A drag that started as a window move never forwards.
         */
        private final class ForwardTouch implements View.OnTouchListener {
            private float downX, downY;
            private float downRawX, downRawY;
            private int startLpX, startLpY;
            private long downAt;
            private boolean draggingWindow;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                float fx = e.getX() / Math.max(1, v.getWidth());
                float fy = e.getY() / Math.max(1, v.getHeight());
                int x = (int) (fx * displayW);
                int y = (int) (fy * displayH);
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getX();
                        downY = e.getY();
                        downRawX = e.getRawX();
                        downRawY = e.getRawY();
                        startLpX = lp.x;
                        startLpY = lp.y;
                        downAt = System.currentTimeMillis();
                        draggingWindow = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        if (!draggingWindow
                                && System.currentTimeMillis() - downAt >= 450
                                && Math.abs(e.getX() - downX) + Math.abs(e.getY() - downY) < dp(12)) {
                            draggingWindow = true;
                        }
                        if (draggingWindow) {
                            lp.x = startLpX + (int) (e.getRawX() - downRawX);
                            lp.y = startLpY + (int) (e.getRawY() - downRawY);
                            try {
                                wm.updateViewLayout(root, lp);
                            } catch (Exception ignored) {
                            }
                        }
                        return true;
                    case MotionEvent.ACTION_UP: {
                        if (draggingWindow) {
                            draggingWindow = false;
                            return true;
                        }
                        float moved = Math.abs(e.getX() - downX) + Math.abs(e.getY() - downY);
                        long held = System.currentTimeMillis() - downAt;
                        if (previewBlocked) return true;
                        // Agent driving: user input disabled until 接管.
                        if (!userTakeover) return true;
                        bg.execute(() -> {
                            try {
                                VirtualDisplayClient client = VirtualDisplayClient.get();
                                if (moved < dp(12) && held < 600) {
                                    JSONObject p = new JSONObject();
                                    p.put("x", x);
                                    p.put("y", y);
                                    client.request("tap", p, 10_000);
                                } else if (moved >= dp(12)) {
                                    JSONObject p = new JSONObject();
                                    p.put("x1", (int) (downX / Math.max(1, v.getWidth()) * displayW));
                                    p.put("y1", (int) (downY / Math.max(1, v.getHeight()) * displayH));
                                    p.put("x2", x);
                                    p.put("y2", y);
                                    p.put("duration_ms", Math.max(80, Math.min(held, 2000)));
                                    client.request("swipe", p, 15_000);
                                }
                            } catch (Exception ignored) {
                            }
                        });
                        return true;
                    }
                    default:
                        return true;
                }
            }
        }

        void pollIfDue() {
            if (!shown || polling || destroyed) return;
            long now = System.currentTimeMillis();
            if (now - lastPollAt < 66) return;
            lastPollAt = now;
            polling = true;
            bg.execute(() -> {
                try {
                    pollOnce();
                } catch (Throwable t) {
                    Log.e(TAG, "preview poll failed", t);
                } finally {
                    polling = false;
                }
            });
        }

        private void pollOnce() {
            VirtualDisplayClient client = VirtualDisplayClient.get();
            if (!client.isAlive() || !client.wasDisplayRunning()) {
                // Display stopped under the window: close, no placeholder.
                hide();
                return;
            }
            try {
              if (System.currentTimeMillis() - lastVisibleCheckAt >= 1000) {
                lastVisibleCheckAt = System.currentTimeMillis();
                JSONObject visible = client.request("visible_packages", new JSONObject(), 10_000);
                JSONArray pkgs = visible.optJSONArray("packages");
                foregroundPkg = pkgs != null && pkgs.length() > 0 ? pkgs.optString(0) : "";
                boolean sensitive = !visible.optBoolean("tasks_readable", false);
                if (pkgs != null) {
                    for (int i = 0; i < pkgs.length(); i++) {
                        String pkg = pkgs.optString(i);
                        if (service.getPackageName().equals(pkg)
                                || (Prefs.sensitiveGuardEnabled(service)
                                        && SensitiveApps.isSensitive(pkg))) {
                            sensitive = true;
                        }
                    }
                }
                previewBlocked = sensitive;
              }
                if (previewBlocked) {
                    // Sensitive app on the virtual display: blank picture.
                    ui.post(() -> frame.setImageBitmap(null));
                    return;
                }
                JSONObject params = new JSONObject();
                // Frame at the window's physical pixel width (180dp), not
                // below it: 320px upscaled into ~500px was the blur. MAA
                // avoids this entirely with SurfaceControl mirror straight
                // into the preview surface (vsync, native res, no JPEG);
                // until the probe gains a binder/fd channel for that
                // (v0.2), polling at native width + q65 is the ceiling.
                params.put("max_width", Math.max(540, dp(180)));
                params.put("quality", 65);
                JSONObject shot = client.request("screenshot", params, 10_000);
                displayW = shot.optInt("screen_width", displayW);
                displayH = shot.optInt("screen_height", displayH);
                String hash = shot.optString("frame_hash", "");
                if (!hash.isEmpty() && hash.equals(lastFrameHash)) return;
                lastFrameHash = hash;
                byte[] jpeg = Base64.decode(shot.optString("base64", ""), Base64.DEFAULT);
                Bitmap bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
                ui.post(() -> {
                    if (bmp != null) frame.setImageBitmap(bmp);
                });
            } catch (Exception ignored) {
                // Next poll retries; a dead probe closes the window above.
            }
        }

    }

    // ----------------------------------------------------------- approval card

    /**
     * Bottom sheet approval card. Content is frozen at request time; cards
     * queue in ApprovalGate and never stack. Returns through the callback
     * exactly once (approve, reject, or the gate's timeout dismisses it).
     */
    void showApprovalCard(ApprovalGate.Request req, java.util.function.Consumer<String> done) {
        ui.post(() -> {
          try {
            LinearLayout card = new LinearLayout(service);
            card.setOrientation(LinearLayout.VERTICAL);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xFF1C2026);
            // 28dp squircle approximation (UI spec §0.1/§4): GradientDrawable
            // only does circular corners, so the radius carries the shape
            // until the Compose card lands.
            bg.setCornerRadius(dp(28));
            bg.setStroke(dp(1), 0xFF2A3038);
            card.setBackground(bg);
            card.setPadding(dp(20), dp(16), dp(20), dp(16));

            // Calm 3dp countdown bar at the top (UI spec §4): drains over
            // the untouched 10s window, refills on touch and then drains
            // over the 60s touch deadline. Blue easing to dark red, never a
            // red flash.
            CountdownBarView countdownBar = new CountdownBarView(service);
            LinearLayout.LayoutParams barLp =
                    new LinearLayout.LayoutParams(-1, Math.max(2, dp(3)));
            barLp.bottomMargin = dp(12);
            card.addView(countdownBar, barLp);

            TextView title = new TextView(service);
            // Shell cards headline the plain-language final purpose, not
            // the tool name or raw statement (m3.19).
            title.setText(req.purpose != null && !req.purpose.isEmpty()
                    ? req.purpose : req.title);
            title.setTextColor(0xFFF1F3F5);
            title.setTextSize(17);
            title.setTypeface(title.getTypeface(), android.graphics.Typeface.BOLD);
            card.addView(title);

            TextView meta = new TextView(service);
            // Immutable identifiers first (audit S-H5): tool and target
            // package are set by policy, not by the agent's card copy.
            StringBuilder metaText = new StringBuilder();
            if (req.toolName != null) metaText.append(req.toolName);
            if (req.targetPackage != null && !req.targetPackage.isEmpty()) {
                if (metaText.length() > 0) metaText.append(" · ");
                metaText.append(req.targetPackage);
            }
            if (metaText.length() > 0) metaText.append(" · ");
            metaText.append(req.sourceLabel);
            if (req.command != null && req.command.length() >= 4000) {
                metaText.append(" · 命令过长已截断显示");
            }
            meta.setText(metaText.toString());
            meta.setTextColor(0xFF9AA4B0);
            meta.setTextSize(12);
            card.addView(meta);

            // Detail level (onboarding/Settings): simple shows only the
            // purpose on shell cards; detailed adds the raw statement.
            boolean hideStatement = req.command != null
                    && Prefs.APPROVAL_DETAIL_SIMPLE.equals(Prefs.approvalDetailLevel(service));
            if (!hideStatement) {
                TextView body = new TextView(service);
                body.setText(req.detail);
                body.setTextColor(0xFFF1F3F5);
                body.setTextSize(14);
                if (req.command != null) {
                    body.setTypeface(android.graphics.Typeface.MONOSPACE);
                    body.setTextSize(13);
                }
                body.setPadding(0, dp(10), 0, 0);
                card.addView(body);
            }

            TextView consequence = new TextView(service);
            consequence.setText(req.consequence);
            consequence.setTextColor(0xFFE3A6AD);
            consequence.setTextSize(13);
            consequence.setPadding(0, dp(8), 0, dp(6));
            card.addView(consequence);

            TextView countdown = new TextView(service);
            countdown.setTextColor(0xFF9AA4B0);
            countdown.setTextSize(12);
            countdown.setPadding(0, 0, 0, dp(14));
            card.addView(countdown);

            LinearLayout row = new LinearLayout(service);
            Button reject = new Button(service);
            reject.setText(R.string.approval_reject);
            reject.setAllCaps(false);
            Button approve = new Button(service);
            approve.setText(R.string.approval_approve);
            approve.setAllCaps(false);
            row.addView(reject, new LinearLayout.LayoutParams(0, dp(52), 1f));
            LinearLayout.LayoutParams approveLp = new LinearLayout.LayoutParams(0, dp(52), 1f);
            approveLp.leftMargin = dp(12);
            row.addView(approve, approveLp);
            card.addView(row);

            WindowManager.LayoutParams lp = overlayParams(-1, -2);
            lp.gravity = Gravity.BOTTOM;
            lp.y = dp(12);
            boolean[] answered = {false};
            long[] lastTouchAtMs = {0};
            long[] lastRefillAtMs = {0};
            Runnable dismiss = () -> {
                try {
                    wm.removeView(card);
                } catch (Exception ignored) {
                }
            };
            reject.setOnClickListener(v -> {
                if (answered[0]) return;
                answered[0] = true;
                dismiss.run();
                done.accept("denied");
            });
            approve.setOnClickListener(v -> {
                if (answered[0]) return;
                answered[0] = true;
                dismiss.run();
                done.accept("approved");
            });
            req.dismissUi = () -> ui.post(() -> {
                if (!answered[0]) {
                    answered[0] = true;
                    dismiss.run();
                }
            });
            // Any touch on the card = user is reading it: policy resets a
            // 60s deadline on each touch (no total cap while they keep
            // touching). Terminal states dismiss the card via dismissUi.
            android.view.View.OnTouchListener touchMark = (v, ev) -> {
                long now = System.currentTimeMillis();
                if (!req.touched) {
                    req.touched = true;
                    countdown.setText(R.string.approval_countdown_held);
                }
                lastTouchAtMs[0] = now;
                // Bar refills on touch, then drains over the fresh 60s
                // deadline. Throttled: a finger resting/dragging on the
                // card fires a stream of moves, each resetting the
                // deadline, and restarting the refill each time would
                // make the bar stutter at full.
                if (now - lastRefillAtMs[0] > 300) {
                    lastRefillAtMs[0] = now;
                    countdownBar.refill();
                }
                // M2: each touch resets the policy 60s deadline.
                if (req.onTouch != null) {
                    try { req.onTouch.run(); } catch (Throwable ignored) {}
                }
                return false;
            };
            card.setOnTouchListener(touchMark);
            reject.setOnTouchListener(touchMark);
            approve.setOnTouchListener(touchMark);
            card.setTranslationY(dp(240));
            try {
                wm.addView(card, lp);
                req.shownAtMs = System.currentTimeMillis();
                card.animate().translationY(0).setDuration(220).start();
                // Countdown to default-deny. Untouched: bar + text drain
                // over the 10s window. Touched: text switches to the held
                // wording and the bar drains over the 60s deadline that
                // each touch resets (mirrors the policy clock). Any
                // terminal state sets answered and stops the tick; the
                // card itself is removed by dismiss/dismissUi as before.
                Runnable[] tick = new Runnable[1];
                tick[0] = () -> {
                  try {
                    if (answered[0]) return;
                    long now = System.currentTimeMillis();
                    if (!req.touched) {
                        long leftMs = req.shownAtMs + ApprovalGate.CLICK_WINDOW_MS - now;
                        long secs = Math.max(0, (leftMs + 999) / 1000);
                        countdown.setText(service.getString(
                                R.string.approval_countdown, secs));
                        countdownBar.setFraction(
                                leftMs / (float) ApprovalGate.CLICK_WINDOW_MS);
                    } else {
                        long leftMs = lastTouchAtMs[0] + 60_000 - now;
                        countdownBar.setFraction(leftMs / 60_000f);
                    }
                    ui.postDelayed(tick[0], 100);
                  } catch (Throwable e) {
                    Log.e(TAG, "approval countdown failed", e);
                  }
                };
                tick[0].run();
            } catch (Throwable e) {
                Log.e(TAG, "approval card addView failed", e);
                if (!answered[0]) { answered[0] = true; done.accept("unavailable"); }
            }
          } catch (Throwable e) {
            // Card construction/show failure: report unavailable through
            // the gate instead of crashing the bridge process.
            Log.e(TAG, "approval card failed", e);
            done.accept("unavailable");
          }
        });
    }

    /**
     * Approval-card countdown bar: a quiet track with a filled portion
     * that drains as the deadline approaches, its colour easing from
     * blue to dark red (calm, low saturation, no flashing). Fraction
     * is time remaining; refill() animates back to full on touch.
     */
    private static final class CountdownBarView extends View {
        private static final int BLUE = 0xFF4C8DFF;
        private static final int AMBER = 0xFFC46A76;
        private static final int TRACK = 0xFF2A3038;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF rect = new android.graphics.RectF();
        private float fraction = 1f;
        private android.animation.ValueAnimator refillAnim;

        CountdownBarView(Context ctx) {
            super(ctx);
        }

        void setFraction(float f) {
            // A running refill owns the fraction until it lands.
            if (refillAnim != null && refillAnim.isRunning()) return;
            float clamped = Math.max(0f, Math.min(1f, f));
            if (Math.abs(clamped - fraction) < 0.001f) return;
            fraction = clamped;
            invalidate();
        }

        void refill() {
            if (refillAnim != null) refillAnim.cancel();
            refillAnim = android.animation.ValueAnimator.ofFloat(fraction, 1f);
            refillAnim.setDuration(180);
            refillAnim.addUpdateListener(a -> {
                fraction = (float) a.getAnimatedValue();
                invalidate();
            });
            refillAnim.start();
        }

        @Override
        protected void onDetachedFromWindow() {
            if (refillAnim != null) refillAnim.cancel();
            super.onDetachedFromWindow();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            if (w == 0 || h == 0) return;
            float r = h / 2f;
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(null);
            paint.setColor(TRACK);
            rect.set(0, 0, w, h);
            canvas.drawRoundRect(rect, r, r, paint);
            float fillW = w * fraction;
            if (fillW <= 0) return;
            // Blue at the leading edge easing to the urgency colour at
            // the tip; the tip colour itself slides blue -> dark red as
            // time runs out.
            int tip = lerpColor(BLUE, AMBER, 1f - fraction);
            paint.setShader(new android.graphics.LinearGradient(
                    0, 0, Math.max(fillW, 1f), 0, BLUE, tip,
                    android.graphics.Shader.TileMode.CLAMP));
            rect.set(0, 0, fillW, h);
            canvas.drawRoundRect(rect, r, r, paint);
            paint.setShader(null);
        }

        private static int lerpColor(int from, int to, float t) {
            float k = Math.max(0f, Math.min(1f, t));
            int r = (int) (((from >> 16) & 0xFF) + (((to >> 16) & 0xFF) - ((from >> 16) & 0xFF)) * k);
            int g = (int) (((from >> 8) & 0xFF) + (((to >> 8) & 0xFF) - ((from >> 8) & 0xFF)) * k);
            int b = (int) ((from & 0xFF) + ((to & 0xFF) - (from & 0xFF)) * k);
            return 0xFF000000 | (r << 16) | (g << 8) | b;
        }
    }

    private int dp(int v) {
        return Math.round(v * service.getResources().getDisplayMetrics().density);
    }

    private float dpf(float v) {
        return v * service.getResources().getDisplayMetrics().density;
    }
}
