package com.siyuan.giftclaim;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.accessibilityservice.GestureDescription;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The accessibility service: it only acts while a run started by the user is going on.
 * It reads the on-screen text of the gift apps, taps with gestures like a finger, and
 * shows a small "停止" strip on the right edge during a run.
 */
public class GiftService extends AccessibilityService {
    static volatile GiftService instance;

    final Handler main = new Handler(Looper.getMainLooper());
    /** Goes up with every tap, swipe, back, home and app launch (the OCR cache is only good until then). */
    volatile int actions;
    volatile long actionAt;
    volatile boolean actionWasSwipe;

    private volatile long lastShot;

    private void acted(boolean swipe) {
        actions++;
        actionAt = System.currentTimeMillis();
        actionWasSwipe = swipe;
    }
    private volatile Engine engine;
    Overlay overlay;

    @Override
    protected void onServiceConnected() {
        instance = this;
        overlay = new Overlay(this);
        work(false);
        Log.app(this, "无障碍服务已连接（空闲）");
    }

    /**
     * Two states. Resting (the service is on, nothing is claimed): no event of any other app reaches this process and the
     * system does not track windows for it. Working (only during a run): the windows and texts of the screen, and the
     * events that keep the system's cache of them fresh; from all apps, because the desktop, 微信 and system dialogs are
     * part of a run. Keys are not asked for in either state.
     */
    void work(boolean on) {
        try {
            AccessibilityServiceInfo i = getServiceInfo();
            if (i == null) return;
            i.eventTypes = on ? AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED : 0;
            i.packageNames = on ? null : new String[]{getPackageName()};
            i.notificationTimeout = on ? 200 : 1000;
            i.flags = on ? AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
                    | AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
                    | AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS : AccessibilityServiceInfo.DEFAULT;
            setServiceInfo(i);              // also empties the cache of texts, which got no updates while resting
            // the window list arrives a moment after it was asked for
            for (int k = 0; on && k < 20 && getWindows().isEmpty(); k++) Thread.sleep(100);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            Log.app(this, "切换" + (on ? "工作" : "空闲") + "状态失败：" + e);
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {}

    @Override
    public void onInterrupt() {}

    @Override
    public boolean onUnbind(Intent intent) {
        stopRun("无障碍服务被关闭");
        instance = null;
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        stopRun("无障碍服务被系统结束");
        instance = null;
        super.onDestroy();
    }

    // ------------------------------------------------------------------ state

    /** Whether the user switched the service on in system settings (it may still be connecting). */
    static boolean enabledInSettings(Context c) {
        String list = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (list == null) return false;
        ComponentName me = new ComponentName(c, GiftService.class);
        for (String item : list.split(":")) {
            ComponentName cn = ComponentName.unflattenFromString(item);
            if (me.equals(cn)) return true;
        }
        return false;
    }

    static boolean ready() { return instance != null; }

    boolean isRunning() {
        Engine e = engine;
        return e != null && e.isRunning();
    }

    /** Starts a run of the given platforms. Returns false if one is already going on. */
    synchronized boolean startRun(List<String> platformIds, String trigger) {
        if (isRunning()) return false;
        engine = new Engine(this, platformIds, trigger);
        engine.start();
        return true;
    }

    void stopRun(String reason) {
        Engine e = engine;
        if (e != null) e.requestStop(reason);
    }

    // ------------------------------------------------------------------ screen

    Rect screen() {
        WindowManager wm = getSystemService(WindowManager.class);
        if (Build.VERSION.SDK_INT >= 30) return wm.getCurrentWindowMetrics().getBounds();
        DisplayMetrics dm = new DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(dm);
        return new Rect(0, 0, dm.widthPixels, dm.heightPixels);
    }

    /**
     * Where a system message banner (heads-up notification) is, or null. The status bar is too low and
     * floating icons at the edge are too narrow to count.
     */
    Rect banner() {
        Rect sc = screen();
        try {
            for (android.view.accessibility.AccessibilityWindowInfo w : getWindows()) {
                if (w.getType() != android.view.accessibility.AccessibilityWindowInfo.TYPE_SYSTEM) continue;
                Rect b = new Rect();
                if (Build.VERSION.SDK_INT >= 33) {
                    android.graphics.Region r = new android.graphics.Region();
                    w.getRegionInScreen(r);
                    b = r.getBounds();
                } else {
                    w.getBoundsInScreen(b);
                }
                if (b.top < sc.top + sc.height() / 4 && b.width() > sc.width() * 0.25
                        && b.height() > 60 * density() && b.height() < sc.height() * 0.6) return b;
            }
        } catch (RuntimeException ignored) {
        }
        return null;
    }

    /** Three short buzzes: something needs the user. */
    void buzz() {
        try {
            android.os.Vibrator v = getSystemService(android.os.Vibrator.class);
            if (v != null && v.hasVibrator()) {
                v.vibrate(android.os.VibrationEffect.createWaveform(new long[]{0, 250, 150, 250, 150, 400}, -1));
            }
        } catch (RuntimeException e) {
            Log.app(this, "振动失败：" + e);
        }
    }

    float density() { return getResources().getDisplayMetrics().density; }

    // ------------------------------------------------------------------ actions

    boolean tap(int x, int y) {
        acted(false);
        Path p = new Path();
        p.moveTo(x, y);
        return gesture(p, 60);
    }

    boolean swipe(int x1, int y1, int x2, int y2, long ms) {
        acted(true);
        return swipeKeepingPage(x1, y1, x2, y2, ms);
    }

    /**
     * Drags the page and holds the finger still before letting go, so that it stops where it was put. A plain swipe
     * leaves the page rolling on: on 12-30 活跃度 was thrown off the top eight times in a row.
     */
    boolean drag(int x1, int y1, int x2, int y2, long ms) {
        acted(true);
        Path p = new Path();
        p.moveTo(x1, y1);
        p.lineTo(x2, y2);
        boolean ok = gesture(p, ms, true);
        actionAt = System.currentTimeMillis();
        return ok;
    }

    /** A swipe that is not meant for the page below (it moves a message banner away). */
    boolean swipeKeepingPage(int x1, int y1, int x2, int y2, long ms) {
        Path p = new Path();
        p.moveTo(x1, y1);
        p.lineTo(x2, y2);
        return gesture(p, ms);
    }

    /** Runs one gesture and waits for it; the overlay lets touches through meanwhile. */
    private boolean gesture(Path path, long ms) { return gesture(path, ms, false); }

    private boolean gesture(Path path, long ms, boolean hold) {
        CountDownLatch done = new CountDownLatch(1);
        AtomicBoolean ok = new AtomicBoolean(false);
        // The strip must really be touch-through before the finger comes down: the window manager applies
        // the flag a little later, and a tap sent at once was swallowed by the strip (emulator 12-22,
        // 去完成 at 2440,725 right under it).
        main.post(() -> { if (overlay != null) overlay.passThrough(true); });
        main.postDelayed(() -> {
            GestureDescription.StrokeDescription move = new GestureDescription.StrokeDescription(path, 0, ms, hold);
            GestureDescription g = new GestureDescription.Builder().addStroke(move).build();
            boolean sent = dispatchGesture(g, new GestureResultCallback() {
                private boolean held = !hold;

                @Override
                public void onCompleted(GestureDescription d) {
                    if (!held) {
                        held = true;
                        float[] end = new float[2];
                        new android.graphics.PathMeasure(path, false).getPosTan(Float.MAX_VALUE, end, null);
                        Path still = new Path();
                        still.moveTo(end[0], end[1]);
                        still.lineTo(end[0] + 1, end[1]);
                        GestureDescription rest = new GestureDescription.Builder()
                                .addStroke(move.continueStroke(still, 0, 250, false)).build();
                        if (dispatchGesture(rest, this, null)) return;
                    }
                    ok.set(true);
                    finish();
                }

                @Override
                public void onCancelled(GestureDescription d) { finish(); }

                private void finish() {
                    main.postDelayed(() -> { if (overlay != null) overlay.passThrough(false); }, 80);
                    done.countDown();
                }
            }, null);
            if (!sent) {
                if (overlay != null) overlay.passThrough(false);
                done.countDown();
            }
        }, 180);
        try {
            done.await(ms + 4000, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        return ok.get();
    }

    void pressBack() {
        acted(false);
        performGlobalAction(GLOBAL_ACTION_BACK);
    }

    void pressHome() {
        acted(false);
        performGlobalAction(GLOBAL_ACTION_HOME);
    }

    void closeShade() {
        if (Build.VERSION.SDK_INT >= 31) performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE);
    }

    /**
     * Opens an app by its name on the desktop, or by one of the package names.
     * fresh = start it from its first page instead of where it was left.
     * Returns the package that was opened, or null.
     */
    String launch(String label, List<String> packages, boolean fresh) {
        PackageManager pm = getPackageManager();
        Intent query = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> apps = pm.queryIntentActivities(query, 0);
        String pkg = null;
        for (ResolveInfo ri : apps) {
            if (label.equals(String.valueOf(ri.loadLabel(pm)).trim())) { pkg = ri.activityInfo.packageName; break; }
        }
        if (pkg == null) {
            for (String p : packages) {
                if (pm.getLaunchIntentForPackage(p) != null) { pkg = p; break; }
            }
        }
        if (pkg == null) {
            for (ResolveInfo ri : apps) {
                if (String.valueOf(ri.loadLabel(pm)).contains(label)) { pkg = ri.activityInfo.packageName; break; }
            }
        }
        if (pkg == null) return null;
        acted(false);
        Intent open = pm.getLaunchIntentForPackage(pkg);
        if (open == null) return null;
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (fresh) open.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK);
        try {
            startActivity(open);
        } catch (RuntimeException e) {
            Log.app(this, "打开 " + label + " 失败：" + e);
            return null;
        }
        return pkg;
    }

    /** Is an app with this name or one of these packages installed? (for the 体检 page) */
    static String installedPackage(Context c, String label, List<String> packages) {
        PackageManager pm = c.getPackageManager();
        Intent query = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo ri : pm.queryIntentActivities(query, 0)) {
            if (label.equals(String.valueOf(ri.loadLabel(pm)).trim())) return ri.activityInfo.packageName;
        }
        for (String p : packages) if (pm.getLaunchIntentForPackage(p) != null) return p;
        return null;
    }

    /** Screenshot of the whole screen (Android 11+), or null. Used only for diagnostics. */
    Bitmap screenshot() {
        if (Build.VERSION.SDK_INT < 30) return null;
        // Android refuses screenshots that follow each other too closely (Android 11: 1 s, later 1/3 s)
        long gap = (Build.VERSION.SDK_INT == 30 ? 1050 : 380) - (System.currentTimeMillis() - lastShot);
        if (gap > 0) {
            try {
                Thread.sleep(gap);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
        }
        lastShot = System.currentTimeMillis();
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<Bitmap> out = new AtomicReference<>();
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, Runnable::run, new TakeScreenshotCallback() {
                @Override
                public void onSuccess(ScreenshotResult result) {
                    try {
                        Bitmap hw = Bitmap.wrapHardwareBuffer(result.getHardwareBuffer(), result.getColorSpace());
                        if (hw != null) {
                            out.set(hw.copy(Bitmap.Config.ARGB_8888, false));
                            hw.recycle();       // 14 MB outside the Java heap, else kept until some later GC
                        }
                        result.getHardwareBuffer().close();
                    } catch (RuntimeException ignored) {
                    }
                    done.countDown();
                }

                @Override
                public void onFailure(int errorCode) { done.countDown(); }
            });
            done.await(4, TimeUnit.SECONDS);
        } catch (Exception ignored) {
        }
        return out.get();
    }
}
