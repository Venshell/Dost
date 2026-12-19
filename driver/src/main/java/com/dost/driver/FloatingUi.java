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
    /** Canonical icon states (see BallState); the ball picks by live state. */
    static final String[] ICON_STATES = BallState.ICON_STATES;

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
    /** Last action that actually controlled a screen; the marquee keys off this, not any action. */
    private volatile long lastControlActionAtMs;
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

    void noteAgentAction(String label, boolean controlling) {
        long now = System.currentTimeMillis();
        lastAgentActionAtMs = now;
        if (controlling) lastControlActionAtMs = now;
        if (label != null && !label.isEmpty()) lastActionLabel = label;
        ui.post(this::refreshBall);
    }

    /**
     * Agent released control (dost_release_control): the ball's working
     * state keys off lastAgentActionAtMs and the preview marquee off
     * lastControlActionAtMs, so zero both instead of letting the 15s
     * window run out.
     */
    void noteAgentReleased() {
        lastAgentActionAtMs = 0L;
        lastControlActionAtMs = 0L;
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
        ui.post(() -> {
            shownIconKey = "";
            refreshBall();
        });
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
        GuardWiring wiring = GuardWiring.peek();
        boolean estop = wiring != null && wiring.estopLocked();
        ballDot.setFullMode(estop
                || Prefs.APPROVAL_FULL.equals(Prefs.approvalMode(service)));
        if (ballView != null) {
            ballView.setContentDescription(service.getString(
                    estop ? R.string.ball_desc_estop : R.string.ball_desc));
        }
        int expr = ballState();
        if (ballIcon != null) {
            boolean dimmed = expr == BallState.SLEEPING
                    || expr == BallState.POWERING_DOWN;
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
            ballFace.setExpression(ballState(),
                    Prefs.ballShape(service), body, eyes);
        }
        loadIconIfNeeded();
    }

    /**
     * Dost's own condition -> canonical ball state mapping (the one
     * place internal conditions are translated; condition names
     * never enter the BallState vocabulary):
     * approval pending -> surprised, paused -> sleeping,
     * virtual display down -> powering-down, recent agent action
     * -> working, otherwise idle.
     */
    private int ballState() {
        if (ApprovalGate.get().hasPending()) return BallState.SURPRISED;
        if (Prefs.isPaused(service)) return BallState.SLEEPING;
        VirtualDisplayClient client = VirtualDisplayClient.get();
        if (!client.isAlive() && client.wasDisplayRunning()) {
            return BallState.POWERING_DOWN;
        }
        if (System.currentTimeMillis() - lastAgentActionAtMs < 15_000) {
            return BallState.WORKING;
        }
        return BallState.IDLE;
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

    private void loadIconIfNeeded() {
        // Priority (BallIconStore): user pick > agent per-state art >
        // built-in expression ball. A missing pick falls through.
        // Agent art is keyed by canonical ball state (BallState), so
        // surprised/sleeping/powering-down art shows in those states too.
        File file = BallIconStore.resolve(BallIconStore.dir(service),
                Prefs.ballIconManual(service), Prefs.ballIconName(service),
                IconPreview.forDisplay(BallState.name(ballState())));
        String key = file == null ? "none"
                : file.getName() + ":" + file.lastModified() + ":" + file.length();
        // Keep the previous decode outcome, including the built-in fallback.
        if (key.equals(shownIconKey)) return;
        shownIconKey = key;
        // Fallback layer 3 is the built-in expression ball, not a static dot.
        if (ballFace != null) {
            ballFace.setVisibility(file == null ? View.VISIBLE : View.GONE);
        }
        ballIcon.setVisibility(file == null ? View.GONE : View.VISIBLE);
        if (file == null) {
            return;
        }
        try {
            // Downsample to ~2x the ball: a 2 MiB file can still be an
            // 8000px image, and decoding it whole would OOM the service.
            int target = Math.max(96, Math.min(512, dp(Prefs.ballSizeDp(service)) * 2));
            Drawable d = null;
            if (Build.VERSION.SDK_INT >= 28) {
                d = ImageDecoder.decodeDrawable(
                        ImageDecoder.createSource(file),
                        (decoder, info, source) -> {
                            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                            decoder.setTargetSampleSize(BallIconStore.sampleSize(
                                    info.getSize().getWidth(),
                                    info.getSize().getHeight(), target));
                        });
            }
            if (d == null) {
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inSampleSize = BallIconStore.sampleSize(
                        bounds.outWidth, bounds.outHeight, target);
                Bitmap bmp = BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
                if (bmp == null) throw new IllegalStateException("undecodable icon");
                ballIcon.setImageBitmap(bmp);
                return;
            }
            ballIcon.setImageDrawable(d);
            if (d instanceof AnimatedImageDrawable) {
                ((AnimatedImageDrawable) d).setRepeatCount(AnimatedImageDrawable.REPEAT_INFINITE);
                ((AnimatedImageDrawable) d).start();
            }
        } catch (Exception e) {
            ballIcon.setImageDrawable(null);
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
     * Canvas code following the reference-engine principles (studied via
     * blessonism/grok-icon-study, no assets copied): flat single-colour
     * standard-shape silhouette drawn upright (true circle, rounded
     * square, symmetric hexagon), polygon
     * eye rings placed by {@link EyeGeometry} (scalar morph in native
     * coordinates, sphere-projection eye placement with per-eye
     * affine curvature, gaze/pointer translation, span constraint
     * last), motion channels on springs at 120Hz substeps, calibrated
     * cell by cell against the local control build (see
     * docs/EYE-AUDIT.zh-CN.md). Shape and colour remain user settings.
     */
    static final class ExpressionBallView extends View {

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path path = new android.graphics.Path();
        private final android.graphics.RectF rect = new android.graphics.RectF();
        /** Current (morphing) eye rings, viewbox coordinates. */
        private final float[][][] rings = new float[2][48][2];
        /** Snapshot the current morph started from. */
        private final float[][][] fromRings = new float[2][48][2];
        /** Scalar morph parameter and its spring velocity. One shared
         *  parameter for every ring point (see EyeGeometry); entry
         *  morphs run stiffer than playlist advances. */
        private float morphX = 1f;
        private float morphVel;
        private float morphStiffness = 8f;
        private int morphTargetIndex;
        private int poolIdx;
        private boolean entryPending = true;
        private long stateAt;
        /** Blink spring + key queue (lid openness, overshoots > 1). */
        private float blinkX = 1f;
        private float blinkVel;
        private float blinkTarget = 1f;
        private final java.util.ArrayDeque<long[]> blinkQueue =
                new java.util.ArrayDeque<>();
        /** Eye-scale boost spring (state emphasis). */
        private float eyeScaleX = 1f;
        private float eyeScaleVel;
        private float gazeVelX;
        private float gazeVelY;
        /** Touch-pointer channel, native units (see EyeGeometry). */
        private float pointerX;
        private float pointerY;
        /** Wink: idle only, one eye, 320ms cycle. */
        private long winkAt = Long.MIN_VALUE / 2;
        private int winkEye;
        private long winkUntil;
        /** Scratch output of {@link #springStep} (avoids allocation). */
        private float springPos;

        /**
         * One semi-implicit Euler spring step; returns new velocity and
         * leaves new position in {@link #springPos}.
         */
        private float springStep(float pos, float vel, float target,
                                 float omega, float zeta, float h, int unused) {
            float accel = omega * omega * (target - pos)
                    - 2f * zeta * omega * vel;
            vel += accel * h;
            springPos = pos + vel * h;
            return vel;
        }
        private int state = BallState.IDLE;
        private String shape = Prefs.BALL_SHAPE_ROUND;
        private int color = 0xFF0A0A0C;
        private int eyeColor = 0xFFFFFDF7;
        private int shownBody = 0xFF0A0A0C;
        private int shownEyes = 0xFFFFFDF7;
        /** Gaze in native units (full deflection EyeGeometry.GAZE_X/Y). */
        private float gazeX;
        private float gazeY;
        private float gazeTargetX;
        private float gazeTargetY;
        private long nextGazeAt;
        // Touch pointer: while the finger is down (or briefly after a
        // tap) the eyes track it on the pointer channel; on release
        // they drift back before the state gaze resumes.
        private float touchGazeX;
        private float touchGazeY;
        private boolean touchHeld;
        private long touchGazeUntil;
        private long touchReturnUntil;
        private long nextBlinkAt;
        private long lastFrameAt;
        private long nextExpressionAt;
        private boolean animating;
        private boolean ringsInit;

        ExpressionBallView(Context ctx) {
            super(ctx);
        }

        void setExpression(int newState, String newShape, int newColor, int newEyeColor) {
            if (state != newState) {
                state = newState;
                blinkQueue.clear();
                blinkVel = 0f;
                blinkTarget = lidTarget();
                winkAt = Long.MIN_VALUE / 2;
                entryPending = true;
                stateAt = System.currentTimeMillis();
                winkUntil = stateAt + 3000 + (long) (Math.random() * 5000);
                nextExpressionAt = 0;
                nextBlinkAt = 0;
                nextGazeAt = 0;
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

        /** Snapshot current rings and restart the morph spring. */
        private void morphTo(int next, float stiffness) {
            if (next == morphTargetIndex && ringsInit) return;
            float t = clamp(morphX, 0f, 1f);
            for (int e = 0; e < 2; e++)
                for (int i = 0; i < 48; i++)
                    for (int a = 0; a < 2; a++) {
                        float from = ringsInit
                                ? fromRings[e][i][a]
                                : GrokBotData.EXPRESSIONS[next][e][i][a];
                        float to = GrokBotData.EXPRESSIONS[morphTargetIndex][e][i][a];
                        fromRings[e][i][a] = from + (to - from) * t;
                    }
            morphTargetIndex = next;
            morphX = ringsInit ? 0f : 1f;
            morphVel = 0f;
            morphStiffness = stiffness;
            ringsInit = true;
        }

        /**
         * Blink key queue: close, overshoot open, settle; sometimes
         * double. Key timings are a subjective retune beyond the
         * control build (close hold to +90ms, overshoot key at
         * +190ms, settle +340ms, paired with the stiffer blink
         * spring below): with the control timings the lid spring
         * never actually closed (min ~0.13) and never overshot
         * (max ~1.00), so the blink read as a mushy half-close.
         */
        private void queueBlink(long now) {
            blinkQueue.add(new long[] {now, 50});
            blinkQueue.add(new long[] {now + 90, 50});
            blinkQueue.add(new long[] {now + 190, 1080});
            blinkQueue.add(new long[] {now + 340, 1000});
            if (Math.random() < 0.14) {
                blinkQueue.add(new long[] {now + 410, 50});
                blinkQueue.add(new long[] {now + 500, 50});
                blinkQueue.add(new long[] {now + 600, 1000});
            }
        }

        /** Resting lid by state when no blink key is queued. */
        private float lidTarget() {
            switch (state) {
                case BallState.POWERING_DOWN:
                    return 0.7f;
                case BallState.SLEEPING:
                    return morphX > 0.85f ? 1f : 0.08f;
                default:
                    return 1f;
            }
        }

        /** Eye-scale boost by state: surprised swells, then settles. */
        private float boostTarget(long now) {
            switch (state) {
                case BallState.SURPRISED: {
                    float et = Math.min((now - stateAt) / 1200f, 1f);
                    return 1.15f - et * 0.08f;
                }
                case BallState.POWERING_DOWN:
                    return 0.97f;
                default:
                    return 1f;
            }
        }

        /** State gaze target in native units; returns the hold ms. */
        private long nextGaze() {
            switch (state) {
                case BallState.WORKING:
                    gazeTargetX = (float) (Math.random() * 0.8 - 0.4)
                            * EyeGeometry.GAZE_X;
                    gazeTargetY = (float) (0.4 + Math.random() * 0.6)
                            * EyeGeometry.GAZE_Y;
                    return cadence(1200, 2400);
                case BallState.SLEEPING:
                    gazeTargetX = (float) (Math.random() * 0.8 - 0.4)
                            * EyeGeometry.GAZE_X;
                    gazeTargetY = (float) (Math.random() * 0.6 - 0.3)
                            * EyeGeometry.GAZE_Y;
                    return cadence(2500, 5000);
                case BallState.POWERING_DOWN:
                    gazeTargetX = (float) (Math.random() * 0.6 - 0.3)
                            * EyeGeometry.GAZE_X;
                    gazeTargetY = (float) (0.6 + Math.random() * 0.4)
                            * EyeGeometry.GAZE_Y;
                    return cadence(2800, 5000);
                case BallState.SURPRISED:
                    gazeTargetX = 0f;
                    gazeTargetY = 0f;
                    return cadence(1600, 2600);
                default: // idle: gaze rests centred, jitter keeps it alive
                    gazeTargetX = 0f;
                    gazeTargetY = 0f;
                    return cadence(2500, 5500);
            }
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
                long[] hold = BallState.EYE_HOLD_MS[state];
                long[] blink = BallState.BLINK_MS[state];
                int[] pool = BallState.EYE_PLAYLIST[state];
                if (entryPending) {
                    // State entry: morph to the playlist head, stiffer.
                    entryPending = false;
                    if (stateAt == 0) stateAt = now;
                    if (winkUntil == 0) {
                        winkUntil = now + 3000 + (long) (Math.random() * 5000);
                    }
                    poolIdx = 0;
                    morphTo(pool[0], 8f);
                    nextExpressionAt = now + cadence(hold[0], hold[1]);
                } else if (now >= nextExpressionAt) {
                    // Playlist advance: never repeats the current eye.
                    nextExpressionAt = now + cadence(hold[0], hold[1]);
                    poolIdx = (poolIdx + 1
                            + (int) (Math.random() * (pool.length - 1)))
                            % pool.length;
                    morphTo(pool[poolIdx], 6f);
                }
                if (blink[1] > 0 && now >= nextBlinkAt) {
                    queueBlink(now);
                    nextBlinkAt = now + cadence(blink[0], blink[1]);
                }
                Long blinkKey = null;
                while (!blinkQueue.isEmpty() && now >= blinkQueue.peek()[0]) {
                    blinkKey = blinkQueue.poll()[1];
                }
                if (blinkKey != null) blinkTarget = blinkKey / 1000f;
                else if (blinkQueue.isEmpty()) blinkTarget = lidTarget();
                // Wink: idle only, every 4.5-10s.
                if (state == BallState.IDLE && now >= winkUntil) {
                    winkAt = now;
                    winkEye = Math.random() < 0.5 ? 0 : 1;
                    winkUntil = now + 4500 + (long) (Math.random() * 5500);
                }
                boolean touchActive = (touchHeld || now < touchGazeUntil)
                        && (state == BallState.IDLE || state == BallState.WORKING);
                boolean returning = !touchActive && now < touchReturnUntil;
                if (now >= nextGazeAt) {
                    nextGazeAt = now + nextGaze();
                }
                if (touchActive) {
                    nextGazeAt = Math.max(nextGazeAt, touchReturnUntil + 400);
                }
                // Spring channels (120Hz substeps, semi-implicit Euler):
                // morph stiffness 8 entry / 6 advance, blink 34
                // (subjective retune, see queueBlink),
                // eye-scale 9 (zeta 0.85), gaze 13 toward state targets
                // in native units. Touch rides the pointer channel,
                // smoothed per 60Hz tick, dt-corrected.
                float dtMs = lastFrameAt == 0 ? 50f
                        : Math.max(8f, Math.min(100f, now - lastFrameAt));
                lastFrameAt = now;
                float colorK = 1f - (float) Math.pow(1f - 0.16f, dtMs / 50f);
                float pointerTx = touchActive
                        ? touchGazeX * EyeGeometry.POINTER_X : 0f;
                float pointerTy = touchActive
                        ? touchGazeY * EyeGeometry.POINTER_Y : 0f;
                float pointerK = 1f - (float) Math.exp(
                        Math.log(1f - 0.16f) * 60f * dtMs / 1000f);
                pointerX += (pointerTx - pointerX) * pointerK;
                pointerY += (pointerTy - pointerY) * pointerK;
                int steps = Math.max(1, (int) Math.ceil(dtMs / (1000f / 120f)));
                float h = dtMs / 1000f / steps;
                for (int s = 0; s < steps; s++) {
                    morphVel = springStep(morphX, morphVel, 1f,
                            morphStiffness, 1f, h, 0);
                    morphX = springPos;
                    blinkVel = springStep(blinkX, blinkVel, blinkTarget,
                            34f, 1f, h, 0);
                    blinkX = springPos;
                    eyeScaleVel = springStep(eyeScaleX, eyeScaleVel,
                            boostTarget(now), 9f, 0.85f, h, 0);
                    eyeScaleX = springPos;
                    gazeVelX = springStep(gazeX, gazeVelX, gazeTargetX,
                            13f, 1f, h, 0);
                    gazeX = springPos;
                    gazeVelY = springStep(gazeY, gazeVelY, gazeTargetY,
                            13f, 1f, h, 0);
                    gazeY = springPos;
                }
                EyeGeometry.lerpRings(fromRings,
                        GrokBotData.EXPRESSIONS[morphTargetIndex],
                        clamp(morphX, 0f, 1f), rings);
                shownBody = lerpColor(shownBody, color, colorK);
                shownEyes = lerpColor(shownEyes, eyeColor, colorK);
                invalidate();
                boolean blinking = !blinkQueue.isEmpty()
                        || Math.abs(blinkX - blinkTarget) > 0.02f
                        || now < winkAt + 320;
                boolean gazeMoving = touchActive
                        || Math.abs(gazeVelX) > 1f
                        || Math.abs(gazeVelY) > 1f
                        || (returning && (Math.abs(gazeX) > 0.3f
                                || Math.abs(gazeY) > 0.2f));
                boolean morphing = Math.abs(morphX - 1f) > 0.01f;
                postDelayed(this,
                        blinking || gazeMoving || morphing ? 16 : 50);
            }
        };

        @Override
        protected void onVisibilityChanged(View changed, int visibility) {
            super.onVisibilityChanged(changed, visibility);
            if (visibility == VISIBLE) startAnim();
        }

        /**
         * Picker shape -> GrokBotData row: circle is the pre-picker
         * default blob row, square the squircle row, hexagon the hex
         * row (face scale 0.91).
         */
        private int shapeIndex() {
            if (Prefs.BALL_SHAPE_ROUNDED_SQUARE.equals(shape)) {
                return GrokBotData.SHAPE_SQUIRCLE;
            }
            if (Prefs.BALL_SHAPE_HEXAGON.equals(shape)) return 8;  // hex
            return GrokBotData.SHAPE_BLOB;                          // circle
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
            if (state == BallState.SURPRISED) {
                float phase = (now % 700) / 700f;
                canvas.translate(0, -(float) Math.sin(phase * Math.PI) * 10f);
            }
            int body = shownBody;
            if (state == BallState.SLEEPING) body = dim(body, 0.55f);
            if (state == BallState.POWERING_DOWN) body = dim(body, 0.7f);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(body);

            float fc = GrokBotData.FACE_CENTER;

            int si = shapeIndex();
            float[] sh = GrokBotData.SHAPES[si];
            // Standard shapes, drawn upright as themselves: circle is
            // a true circle, rounded_square an upright rounded square,
            // hexagon a symmetric rounded hexagon. No thickness
            // extrusion and no whole-body tilt — layering those on a
            // standard outline only stretches it into a tilted oval /
            // widened rectangle / irregular hexagon. Eyes are placed
            // on the same outline by EyeGeometry's sphere projection.
            canvas.translate(fc, fc);
            canvas.scale(0.92f, 0.92f);
            canvas.translate(-fc, -fc);
            float[][] outline = outlinePoints(si, sh);
            bodyPathAt(si, sh);
            android.graphics.Path bodyPath = new android.graphics.Path(path);
            canvas.save();
            canvas.drawPath(bodyPath, paint);
            canvas.clipPath(bodyPath);

            // Shape eye parameters: face scale, eye-scale proportion
            // and drawn/native body size, calibrated per shape so eye
            // proportions relative to the standard body match the
            // control build (docs/EYE-AUDIT.zh-CN.md).
            float faceScaleX = sh[2];
            float faceScaleY = sh[3];
            float eyeScaleProp = 1f;
            float bodyScale = 210f / 228.541f;
            if (Prefs.BALL_SHAPE_ROUNDED_SQUARE.equals(shape)) {
                eyeScaleProp = 1.095f;
                bodyScale = 210f / 228.44f;
            } else if (Prefs.BALL_SHAPE_HEXAGON.equals(shape)) {
                eyeScaleProp = 0.979f;
                bodyScale = 210f / 238.92f;
            }
            boolean touchActive = (touchHeld || now < touchGazeUntil)
                    && (state == BallState.IDLE || state == BallState.WORKING);
            int wink = now < winkAt + 320 ? winkEye : -1;
            float winkFrac = wink >= 0 ? (now - winkAt) / 320f : 0f;
            EyeGeometry.Result placed = EyeGeometry.place(
                    rings, fc, faceScaleX, faceScaleY,
                    eyeScaleProp, bodyScale,
                    gazeX, gazeY, pointerX, pointerY, touchActive,
                    blinkX, eyeScaleX, clamp(morphX, 0f, 1f),
                    wink, winkFrac, true, now, outline);
            paint.setColor(shownEyes);
            for (int e = 0; e < 2; e++) {
                if (!placed.visible[e]) continue;
                path.reset();
                for (int k = 0; k < 48; k++) {
                    if (k == 0) path.moveTo(placed.points[e][k][0],
                            placed.points[e][k][1]);
                    else path.lineTo(placed.points[e][k][0],
                            placed.points[e][k][1]);
                }
                path.close();
                canvas.drawPath(path, paint);
            }
            canvas.restore();
            canvas.restore();
        }

        /**
         * Body silhouette from the shape table (CSS border-radius), as
         * before the picker; hexagon is a true rounded polygon so it
         * reads as itself, not as a rounded rectangle.
         */
        private void bodyPathAt(int si, float[] sh) {
            float bw = 210f * sh[6];
            float bh = 210f * sh[7];
            float fc = GrokBotData.FACE_CENTER;
            float left = fc - bw / 2;
            float top = GrokBotData.FACE_CENTER - bh / 2;
            path.reset();
            if (Prefs.BALL_SHAPE_HEXAGON.equals(shape)) {
                float rx = bw / 2, ry = bh / 2;
                float[][] pts = new float[6][2];
                for (int i = 0; i < 6; i++) {
                    double a = Math.PI / 3 * i - Math.PI / 2;
                    pts[i][0] = fc + rx * (float) Math.cos(a);
                    pts[i][1] = GrokBotData.FACE_CENTER + ry * (float) Math.sin(a);
                }
                roundedPolygon(pts, 18f);
                return;
            }
            float[] radii = parseRadius(GrokBotData.SHAPE_RADIUS[si], bw, bh);
            rect.set(left, top, left + bw, top + bh);
            path.addRoundRect(rect, radii, android.graphics.Path.Direction.CW);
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

        /** Sampled outline points of the standard body shape. */
        private float[][] outlinePoints(int si, float[] sh) {
            float bw = 210f * sh[6];
            float bh = 210f * sh[7];
            float cx = GrokBotData.FACE_CENTER;
            float cy = GrokBotData.FACE_CENTER;
            java.util.ArrayList<float[]> pts = new java.util.ArrayList<>();
            if (Prefs.BALL_SHAPE_HEXAGON.equals(shape)) {
                float[][] verts = new float[6][2];
                for (int i = 0; i < 6; i++) {
                    double a = Math.PI / 3 * i - Math.PI / 2;
                    verts[i][0] = cx + bw / 2 * (float) Math.cos(a);
                    verts[i][1] = cy + bh / 2 * (float) Math.sin(a);
                }
                for (int i = 0; i < 6; i++) {
                    float[] a = toward(verts[i], verts[(i + 5) % 6], 18f);
                    float[] b = toward(verts[i], verts[(i + 1) % 6], 18f);
                    for (int k = 0; k <= 8; k++) {
                        float t = k / 8f, u = 1 - t;
                        pts.add(new float[]{
                                u * u * a[0] + 2 * u * t * verts[i][0] + t * t * b[0],
                                u * u * a[1] + 2 * u * t * verts[i][1] + t * t * b[1]});
                    }
                }
            } else {
                float[] radii = parseRadius(GrokBotData.SHAPE_RADIUS[si], bw, bh);
                // Corner centres + start angles: TL, TR, BR, BL.
                float[][] corners = {
                        {cx - bw / 2 + radii[0], cy - bh / 2 + radii[1], 180},
                        {cx + bw / 2 - radii[2], cy - bh / 2 + radii[3], 270},
                        {cx + bw / 2 - radii[4], cy + bh / 2 - radii[5], 0},
                        {cx - bw / 2 + radii[6], cy + bh / 2 - radii[7], 90},
                };
                for (int c = 0; c < 4; c++) {
                    float rx = radii[c * 2], ry = radii[c * 2 + 1];
                    for (int k = 0; k <= 24; k++) {
                        double a = Math.toRadians(corners[c][2] + 90.0 * k / 24);
                        pts.add(new float[]{
                                corners[c][0] + rx * (float) Math.cos(a),
                                corners[c][1] + ry * (float) Math.sin(a)});
                    }
                }
            }
            return pts.toArray(new float[0][]);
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
                    && System.currentTimeMillis() - lastControlActionAtMs < 15_000;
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

        /**
         * Keep the mini-window's aspect matched to the display's, so a
         * landscape display (orientation adaptation) shows a wide
         * window instead of a cropped portrait one. Touch mapping uses
         * displayW/displayH fractions, so it follows automatically.
         * Area stays roughly constant; the window is clamped on screen.
         */
        private void adaptAspect() {
            if (lp == null || root == null || displayW <= 0 || displayH <= 0) return;
            float aspect = (float) displayW / displayH;
            int targetW, targetH;
            if (aspect >= 1f) {
                targetW = dp(320);
                targetH = Math.round(targetW / aspect);
            } else {
                targetW = dp(180);
                targetH = Math.round(targetW / aspect);
                if (targetH > dp(440)) {
                    targetH = dp(440);
                    targetW = Math.round(targetH * aspect);
                }
            }
            if (Math.abs(targetW - lp.width) < dp(4)
                    && Math.abs(targetH - lp.height) < dp(4)) return;
            final int w = targetW;
            final int h = targetH;
            ui.post(() -> {
                if (lp == null || root == null) return;
                lp.width = w;
                lp.height = h;
                android.util.DisplayMetrics dm =
                        service.getResources().getDisplayMetrics();
                lp.x = Math.max(0, Math.min(lp.x, dm.widthPixels - lp.width));
                lp.y = Math.max(0, Math.min(lp.y, dm.heightPixels - lp.height));
                if (shown) {
                    try {
                        wm.updateViewLayout(root, lp);
                    } catch (Exception ignored) {
                    }
                }
            });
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
                adaptAspect();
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
            if (req.cancelled) return;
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
            // Anti card-bombing: with more cards queued, one tap rejects
            // the whole queue; the entry is always on the visible card.
            Button rejectAll = null;
            if (req.onRejectAll != null) {
                rejectAll = new Button(service);
                rejectAll.setText(req.queueTotal > 1
                        ? service.getString(R.string.approval_reject_all, req.queueTotal)
                        : service.getString(R.string.approval_reject_all_plain));
                rejectAll.setAllCaps(false);
                LinearLayout.LayoutParams raLp =
                        new LinearLayout.LayoutParams(-1, dp(48));
                raLp.topMargin = dp(10);
                card.addView(rejectAll, raLp);
            }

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
            if (rejectAll != null) {
                rejectAll.setOnClickListener(v -> {
                    if (answered[0]) return;
                    answered[0] = true;
                    dismiss.run();
                    // Policy finishes every queued card as rejected,
                    // this one included; done is not called twice
                    // because finishPending is outcome-guarded.
                    try { req.onRejectAll.run(); } catch (Throwable ignored) {}
                });
            }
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
                if (req.cancelled) return;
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
