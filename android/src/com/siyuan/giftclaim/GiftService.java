package com.siyuan.giftclaim;

import android.accessibilityservice.AccessibilityService;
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
import android.view.KeyEvent;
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
    private volatile Engine engine;
    Overlay overlay;

    @Override
    protected void onServiceConnected() {
        instance = this;
        overlay = new Overlay(this);
        Log.app(this, "无障碍服务已连接");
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

    /** Volume down stops a run (the key is swallowed only while a run is going on). */
    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        Engine e = engine;
        boolean running = e != null && e.isRunning();
        if (running) Log.app(this, "按键 " + KeyEvent.keyCodeToString(event.getKeyCode()) + " " + event.getAction());
        if (running && event.getKeyCode() == KeyEvent.KEYCODE_VOLUME_DOWN) {
            if (event.getAction() == KeyEvent.ACTION_DOWN) e.requestStop("按了音量下键");
            return true;
        }
        return false;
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

    /** Is a system message banner (heads-up notification) covering this point? The status bar does not count. */
    boolean bannerAt(int x, int y) {
        Rect sc = screen();
        try {
            for (android.view.accessibility.AccessibilityWindowInfo w : getWindows()) {
                if (w.getType() != android.view.accessibility.AccessibilityWindowInfo.TYPE_SYSTEM) continue;
                Rect b = new Rect();
                if (Build.VERSION.SDK_INT >= 33) {
                    android.graphics.Region r = new android.graphics.Region();
                    w.getRegionInScreen(r);
                    if (!r.contains(x, y)) continue;
                    b = r.getBounds();
                } else {
                    w.getBoundsInScreen(b);
                }
                if (b.contains(x, y) && b.top < sc.top + sc.height() / 4
                        && b.height() > 60 * density() && b.height() < sc.height() * 0.6) return true;
            }
        } catch (RuntimeException ignored) {
        }
        return false;
    }

    float density() { return getResources().getDisplayMetrics().density; }

    // ------------------------------------------------------------------ actions

    boolean tap(int x, int y) {
        Path p = new Path();
        p.moveTo(x, y);
        return gesture(p, 60);
    }

    boolean swipe(int x1, int y1, int x2, int y2, long ms) {
        Path p = new Path();
        p.moveTo(x1, y1);
        p.lineTo(x2, y2);
        return gesture(p, ms);
    }

    /** Runs one gesture and waits for it; the overlay lets touches through meanwhile. */
    private boolean gesture(Path path, long ms) {
        actions++;
        CountDownLatch done = new CountDownLatch(1);
        AtomicBoolean ok = new AtomicBoolean(false);
        // The strip must really be touch-through before the finger comes down: the window manager applies
        // the flag a little later, and a tap sent at once was swallowed by the strip (emulator 12-22,
        // 去完成 at 2440,725 right under it).
        main.post(() -> { if (overlay != null) overlay.passThrough(true); });
        main.postDelayed(() -> {
            GestureDescription g = new GestureDescription.Builder()
                    .addStroke(new GestureDescription.StrokeDescription(path, 0, ms)).build();
            boolean sent = dispatchGesture(g, new GestureResultCallback() {
                @Override
                public void onCompleted(GestureDescription d) {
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
        actions++;
        performGlobalAction(GLOBAL_ACTION_BACK);
    }

    void pressHome() {
        actions++;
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
        actions++;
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
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<Bitmap> out = new AtomicReference<>();
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, getMainExecutor(), new TakeScreenshotCallback() {
                @Override
                public void onSuccess(ScreenshotResult result) {
                    try {
                        Bitmap hw = Bitmap.wrapHardwareBuffer(result.getHardwareBuffer(), result.getColorSpace());
                        if (hw != null) out.set(hw.copy(Bitmap.Config.ARGB_8888, false));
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
