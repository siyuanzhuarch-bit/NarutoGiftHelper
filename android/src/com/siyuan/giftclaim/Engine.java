package com.siyuan.giftclaim;

import android.content.Intent;
import android.graphics.Rect;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Runs the steps in rules.json for each chosen platform, one after another.
 * A required step that cannot be done ends that platform with a clear reason and saves the
 * screen as evidence; the next platform still runs. See docs/RULES.md for every step type.
 */
final class Engine extends Thread {
    static final Set<String> OPS = new HashSet<>(Arrays.asList(
            "launch", "desktop", "home", "back", "wait", "tap", "tapRow", "tapNear", "tapAll",
            "if", "scrollTo", "swipe", "backTo", "note", "stop"));

    static final class Fail extends RuntimeException {
        Fail(String m) { super(m); }
    }

    static final class Stopped extends RuntimeException {}

    static final class Done extends RuntimeException {}

    private final GiftService s;
    private final Finder f;
    private final List<String> ids;
    private final String trigger;
    private final Random rnd = new Random();
    private volatile boolean running = true;
    private volatile String stopReason;
    private RunReport report;
    private RunReport.Platform cur;
    private long deadline;
    private int shotNo;

    Engine(GiftService s, List<String> ids, String trigger) {
        super("gift-engine");
        this.s = s;
        this.f = new Finder(s);
        this.ids = new ArrayList<>(ids);
        this.trigger = trigger;
    }

    boolean isRunning() { return running; }

    void requestStop(String why) {
        if (stopReason == null) stopReason = why;
    }

    @Override
    public void run() {
        try {
            body();
        } catch (Throwable t) {
            Log.app(s, "运行异常结束：" + android.util.Log.getStackTraceString(t));
            s.overlay.hide();
            Launch.toast(s, "运行出错：" + t);
        } finally {
            running = false;
        }
    }

    private void body() {
        Rules rules = Rules.load(s);
        report = RunReport.begin(s, trigger, rules);
        Log.app(s, "开始运行（" + trigger + "）：" + ids + "，规则 " + report.rules);
        s.closeShade();
        s.overlay.show(() -> requestStop("点了停止"));
        try {
            List<JSONObject> chosen = new ArrayList<>();
            for (JSONObject p : rules.platforms()) if (ids.contains(p.optString("id"))) chosen.add(p);
            int n = 0;
            for (JSONObject p : chosen) {
                if (stopReason != null) break;
                n++;
                cur = new RunReport.Platform();
                cur.id = p.optString("id");
                cur.name = p.optString("name");
                report.platforms.add(cur);
                s.overlay.status(n + "/" + chosen.size() + " " + cur.name);
                long t0 = System.currentTimeMillis();
                deadline = t0 + p.optLong("maxSeconds", 240) * 1000;
                try {
                    exec(p.optJSONArray("steps"));
                    if (cur.notes.isEmpty()) cur.note("完成");
                } catch (Done d) {
                    // the rules ended this platform early on purpose
                } catch (Fail e) {
                    cur.status = RunReport.FAIL;
                    cur.error = e.getMessage();
                    line("❌ " + e.getMessage());
                    evidence("fail", e.getMessage());
                } catch (Stopped e) {
                    cur.status = RunReport.STOPPED;
                    cur.error = "已停止";
                    break;
                } catch (RuntimeException e) {
                    cur.status = RunReport.FAIL;
                    cur.error = "程序出错：" + e;
                    line("❌ 程序出错：" + android.util.Log.getStackTraceString(e));
                    evidence("crash", String.valueOf(e));
                } finally {
                    cur.ms = System.currentTimeMillis() - t0;
                    Log.app(s, cur.name + " → " + cur.status + " " + String.join("；", cur.notes) + " " + cur.error);
                }
            }
        } finally {
            report.stop = stopReason == null ? "" : stopReason;
            report.end = System.currentTimeMillis();
            s.overlay.hide();
            RunReport.save(s, report);
            Diag.prune(s);
            Prefs.of(s).edit().putString(Prefs.LAST_DAY, Prefs.today()).apply();
            running = false;
            Log.app(s, "运行结束：" + report.overall() + (report.stop.isEmpty() ? "" : "（" + report.stop + "）"));
            try {
                Intent show = new Intent(s, MainActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        .putExtra(MainActivity.EXTRA_REPORT, report.id);
                s.startActivity(show);
            } catch (RuntimeException e) {
                Log.app(s, "打开结果页失败：" + e);
            }
            Net.uploadAsync(s, report);
        }
    }

    // ------------------------------------------------------------------ interpreter

    private void exec(JSONArray steps) {
        if (steps == null) return;
        for (int i = 0; i < steps.length(); i++) {
            JSONObject st = steps.optJSONObject(i);
            if (st != null) step(st);
        }
    }

    private void step(JSONObject st) {
        check();
        String op = st.optString("op");
        switch (op) {
            case "wait":
                pause(st.optLong("ms", 1000));
                return;
            case "home":
                s.pressHome();
                line("回到桌面");
                pause(st.optLong("after", 1200));
                return;
            case "back":
                s.pressBack();
                line("返回");
                pause(st.optLong("after", 1500));
                return;
            case "note":
                note(st);
                return;
            case "stop":
                if (st.has("msg")) note(st);
                line("本平台到此结束");
                throw new Done();
            case "swipe":
                for (int i = 0; i < st.optInt("times", 1); i++) swipe(st.optString("dir", "up"));
                return;
            case "if": {
                Finder.Spec sp = spec(st, "exists");
                boolean yes = waitFirst(sp, st.optLong("timeout", 0)) != null;
                if (st.optBoolean("not")) yes = !yes;
                line("看看有没有「" + sp.show() + "」：" + (yes ? "有" : "没有"));
                exec(st.optJSONArray(yes ? "then" : "else"));
                return;
            }
            default:
                action(op, st);
        }
    }

    private void action(String op, JSONObject st) {
        boolean ok;
        String what;
        switch (op) {
            case "launch":
                what = "打开「" + st.optString("app") + "」";
                ok = launch(st);
                break;
            case "desktop":
                what = "从桌面打开「" + st.optString("icon") + "」";
                ok = desktop(st);
                break;
            case "tap":
                what = "「" + spec(st, "t").show() + "」";
                ok = tap(st);
                break;
            case "tapRow":
                what = "「" + spec(st, "row").show() + "」那一行的「" + st.optString("btn") + "」";
                ok = tapRow(st);
                break;
            case "tapNear":
                what = "「" + spec(st, "anchor").show() + "」附近的按钮";
                ok = tapNear(st);
                break;
            case "tapAll":
                what = "「" + spec(st, "t").show() + "」";
                ok = tapAll(st);
                break;
            case "scrollTo":
                what = "「" + spec(st, "t").show() + "」";
                ok = scrollTo(st);
                break;
            case "backTo":
                what = "回到「" + spec(st, "t").show() + "」";
                ok = backTo(st);
                break;
            default:
                throw new Fail("规则里有不认识的步骤 " + op);
        }
        if (ok) {
            if (st.has("ok")) cur.note(st.optString("ok"));
            exec(st.optJSONArray("then"));
            return;
        }
        if (st.has("else")) {
            line("没找到 " + what);
            exec(st.optJSONArray("else"));
            return;
        }
        if (st.optBoolean("optional")) {
            line("跳过（没找到 " + what + "）");
            return;
        }
        throw new Fail(st.optString("fail", "没找到 " + what));
    }

    private void note(JSONObject st) {
        String msg = st.optString("msg");
        String level = st.optString("level", "ok");
        line((level.equals("ok") ? "记下：" : "⚠ ") + msg);
        if (level.equals("fail")) {
            cur.notes.add(msg);
            cur.status = RunReport.FAIL;
        } else if (level.equals("warn")) {
            cur.warn(msg);
        } else {
            cur.note(msg);
        }
        if (!level.equals("ok") && st.optBoolean("evidence", true)) evidence(level, msg);
    }

    // ------------------------------------------------------------------ steps

    private boolean launch(JSONObject st) {
        String app = st.optString("app");
        List<String> pkgs = new ArrayList<>();
        JSONArray a = st.optJSONArray("packages");
        if (a != null) for (int i = 0; i < a.length(); i++) pkgs.add(a.optString(i));
        if (st.optBoolean("homeFirst", false)) {
            // Android 14 may carry out a Home press late and cover the app just opened: wait it out
            s.pressHome();
            pause(2000);
        }
        String pkg = s.launch(app, pkgs, st.optBoolean("fresh", true));
        if (pkg == null) {
            line("没能打开「" + app + "」");
            String why = st.optString("fail", "手机上没找到「" + app + "」，或系统不让打开");
            if (!st.optBoolean("optional") && !st.has("else")) throw new Fail(why);
            return false;
        }
        line("打开「" + app + "」（" + pkg + "）");
        long wait = st.optLong("wait", 6000);
        if (!inFront(pkg, Math.min(wait, 8000))) {
            line("「" + app + "」没有出现在前台（现在是 " + f.foreground() + "），再打开一次");
            s.launch(app, pkgs, false);
            if (!inFront(pkg, 8000)) {
                String why = "「" + app + "」打不开或被挡住（前台是 " + f.foreground() + "）";
                if (!st.optBoolean("optional") && !st.has("else")) throw new Fail(why);
                line(why);
                return false;
            }
        }
        pause(wait);
        return true;
    }

    /** Waits until the app's window is on screen; a system "isn't responding" dialog gets 等待. */
    private boolean inFront(String pkg, long timeout) {
        long end = System.currentTimeMillis() + timeout;
        while (true) {
            check();
            List<String> fg = f.foreground();
            if (fg.contains(pkg)) return true;
            if (!fg.isEmpty() && "android".equals(fg.get(0))) waitOnSystemDialog();
            if (System.currentTimeMillis() >= end) return false;
            pause(300);
        }
    }

    private boolean desktop(JSONObject st) {
        Finder.Spec icon = new Finder.Spec(st.optString("icon"), true, 0, 1);
        Finder.Spec folder = new Finder.Spec(st.optString("folder", "文件夹"), true, 0, 1);
        s.pressHome();
        pause(1500);
        s.pressHome();   // a second press goes to the main desktop page on most launchers
        pause(1200);
        int pages = st.optInt("pages", 4);
        List<String> moves = new ArrayList<>();
        moves.add("");
        for (int i = 0; i < pages; i++) moves.add("left");
        for (int i = 0; i < pages * 2; i++) moves.add("right");
        for (String move : moves) {
            check();
            if (!move.isEmpty()) swipe(move);
            if (tapIfPresent(icon, 800)) return true;
            if (tapIfPresent(folder, 500)) {
                pause(1500);
                if (tapIfPresent(icon, 2500)) return true;
                s.pressBack();
                pause(800);
            }
        }
        return false;
    }

    private boolean tap(JSONObject st) {
        Finder.Hit h = waitFirst(spec(st, "t"), st.optLong("timeout", 5000));
        if (h == null) return false;
        int x = h.cx() + (int) Math.round(st.optDouble("dx", 0) * h.h());
        int y = h.cy() + (int) Math.round(st.optDouble("dy", 0) * h.h());
        tapAt(x, y, h.label);
        pause(st.optLong("after", 1500));
        return true;
    }

    private boolean tapRow(JSONObject st) {
        Finder.Spec row = spec(st, "row");
        Finder.Spec btn = new Finder.Spec(st.optString("btn"), st.optBoolean("btnExact", true), 0, 1);
        long end = System.currentTimeMillis() + st.optLong("timeout", 3000);
        float minTol = 28 * s.density();
        while (true) {
            check();
            List<Finder.Hit> all = f.all();
            List<Finder.Hit> rows = f.filter(all, row);
            List<Finder.Hit> btns = f.filter(all, btn);
            Finder.Hit best = null;
            Finder.Hit bestRow = null;
            long bestScore = Long.MAX_VALUE;
            for (Finder.Hit r : rows) {
                float tol = Math.max(r.h() * 1.6f, minTol);
                for (Finder.Hit b : btns) {
                    int dy = Math.abs(b.cy() - r.cy());
                    if (dy > tol) continue;
                    long score = dy * 10000L + Math.abs(b.cx() - r.cx());
                    if (score < bestScore) {
                        bestScore = score;
                        best = b;
                        bestRow = r;
                    }
                }
            }
            if (best != null) {
                line("「" + bestRow.label + "」那一行：");
                tapAt(best.cx(), best.cy(), best.label);
                pause(st.optLong("after", 1800));
                return true;
            }
            if (System.currentTimeMillis() >= end) return false;
            pause(400);
        }
    }

    private boolean tapNear(JSONObject st) {
        Finder.Spec anchor = spec(st, "anchor");
        Finder.Spec ref = st.has("sameRowAs")
                ? new Finder.Spec(st.optString("sameRowAs"), st.optBoolean("refExact", true), 0, 1) : null;
        double tol = st.optDouble("rowTol", 4);
        long end = System.currentTimeMillis() + st.optLong("timeout", 3000);
        while (true) {
            check();
            List<Finder.Hit> all = f.all();
            List<Finder.Hit> anchors = f.filter(all, anchor);
            if (ref != null) {
                List<Finder.Hit> refs = f.filter(all, ref);
                List<Finder.Hit> kept = new ArrayList<>();
                for (Finder.Hit a : anchors) {
                    for (Finder.Hit r : refs) {
                        if (Math.abs(a.cy() - r.cy()) <= r.h() * tol) {
                            kept.add(a);
                            break;
                        }
                    }
                }
                anchors = kept;
            }
            if (!anchors.isEmpty()) {
                Finder.Hit a = anchors.get(0);
                if ("rightmost".equals(st.optString("pick"))) {
                    for (Finder.Hit x : anchors) if (x.cx() > a.cx()) a = x;
                }
                Rect sc = s.screen();
                int x = clamp(a.cx() + (int) Math.round(st.optDouble("dx", 0) * a.h()), sc.left + 2, sc.right - 2);
                int y = clamp(a.cy() + (int) Math.round(st.optDouble("dy", 0) * a.h()), sc.top + 2, sc.bottom - 2);
                tapAt(x, y, "「" + a.label + "」旁边");
                pause(st.optLong("after", 1500));
                return true;
            }
            if (System.currentTimeMillis() >= end) return false;
            pause(400);
        }
    }

    private boolean tapAll(JSONObject st) {
        Finder.Spec sp = spec(st, "t");
        int max = st.optInt("max", 10);
        int scroll = st.optInt("scroll", 0);
        boolean guard = st.optBoolean("guard", false);
        Map<String, Integer> seen = new HashMap<>();
        int count = 0;
        for (int i = 0; i < max; i++) {
            check();
            Finder.Hit h = firstUnseen(sp, seen, guard);
            for (int k = 0; h == null && k < scroll; k++) {
                swipe(st.optString("dir", "up"));
                h = firstUnseen(sp, seen, guard);
            }
            if (h == null) break;
            if (guard) seen.put(key(h), 1);
            tapAt(h.cx(), h.cy(), h.label);
            count++;
            pause(st.optLong("after", 1500));
            exec(st.optJSONArray("each"));
        }
        if (st.has("report")) cur.note(st.optString("report").replace("{n}", String.valueOf(count)));
        line("「" + sp.show() + "」共点了 " + count + " 次");
        return true;
    }

    private Finder.Hit firstUnseen(Finder.Spec sp, Map<String, Integer> seen, boolean guard) {
        for (Finder.Hit h : f.find(sp)) {
            if (!guard || !seen.containsKey(key(h))) return h;
        }
        return null;
    }

    private static String key(Finder.Hit h) { return h.label + "@" + (h.cy() / Math.max(8, h.h())); }

    private boolean scrollTo(JSONObject st) {
        Finder.Spec sp = spec(st, "t");
        int max = st.optInt("max", 4);
        if (waitFirst(sp, st.optLong("timeout", 1500)) != null) return true;
        for (int i = 0; i < max; i++) {
            swipe(st.optString("dir", "up"));
            if (waitFirst(sp, 600) != null) return true;
        }
        return false;
    }

    private boolean backTo(JSONObject st) {
        Finder.Spec target = spec(st, "t");
        Finder.Spec tab = st.has("tab") ? new Finder.Spec(st.optString("tab"), true,
                (float) region(st, "tabRegion", 0, 0), (float) region(st, "tabRegion", 1, 1)) : null;
        int max = st.optInt("max", 3);
        for (int i = 0; i < max; i++) {
            if (waitFirst(target, 1500) != null) return true;
            if (tab != null && tapIfPresent(tab, 500)) {
                pause(2500);
                continue;
            }
            s.pressBack();
            line("返回");
            pause(2000);
        }
        return waitFirst(target, 1500) != null;
    }

    // ------------------------------------------------------------------ helpers

    /** Taps 等待 / Wait on a system "… isn't responding" dialog (never 关闭应用). */
    private void waitOnSystemDialog() {
        List<Finder.Hit> all = f.all();
        boolean anr = false;
        for (Finder.Hit h : all) {
            if ("android".equals(h.pkg) && (h.label.contains("无响应") || h.label.contains("没有响应")
                    || h.label.contains("isn'tresponding") || h.label.contains("notresponding"))) anr = true;
        }
        if (!anr) return;
        for (Finder.Hit h : all) {
            if ("android".equals(h.pkg) && (h.label.equals("等待") || h.label.equalsIgnoreCase("Wait"))) {
                line("系统弹出「" + "无响应" + "」对话框，点「" + h.label + "」");
                tapAt(h.cx(), h.cy(), h.label);
                pause(1500);
                return;
            }
        }
    }

    private boolean tapIfPresent(Finder.Spec sp, long timeout) {
        Finder.Hit h = waitFirst(sp, timeout);
        if (h == null) return false;
        tapAt(h.cx(), h.cy(), h.label);
        return true;
    }

    private Finder.Hit waitFirst(Finder.Spec sp, long timeout) {
        long end = System.currentTimeMillis() + timeout;
        while (true) {
            check();
            List<Finder.Hit> hits = f.find(sp);
            if (!hits.isEmpty()) return hits.get(0);
            if (System.currentTimeMillis() >= end) return null;
            pause(400);
        }
    }

    private void tapAt(int x, int y, String label) {
        String l = label.length() > 16 ? label.substring(0, 16) + "…" : label;
        line("点「" + l + "」 @" + x + "," + y);
        if (!s.tap(x, y)) line("⚠ 点击手势没有发出去（系统拒绝），重试一次");
        else return;
        pause(500);
        if (!s.tap(x, y)) throw new Fail("系统不让点屏幕（无障碍手势被拒绝），请在体检里检查无障碍是否开着");
    }

    private void swipe(String dir) {
        Rect sc = s.screen();
        int cx = sc.centerX(), cy = sc.centerY(), w = sc.width(), h = sc.height();
        switch (dir) {
            case "down":
                s.swipe(cx, sc.top + (int) (h * 0.35), cx, sc.top + (int) (h * 0.72), 450);
                break;
            case "left":
                s.swipe(sc.left + (int) (w * 0.8), cy, sc.left + (int) (w * 0.2), cy, 300);
                break;
            case "right":
                s.swipe(sc.left + (int) (w * 0.2), cy, sc.left + (int) (w * 0.8), cy, 300);
                break;
            default:
                s.swipe(cx, sc.top + (int) (h * 0.72), cx, sc.top + (int) (h * 0.35), 450);
        }
        line("滑动 " + dir);
        pause(1100);
    }

    private Finder.Spec spec(JSONObject st, String key) {
        String t = st.optString(key, "");
        if (t.isEmpty()) throw new Fail("规则缺少 " + key);
        return new Finder.Spec(t, st.optBoolean("exact", false),
                (float) region(st, "region", 0, 0), (float) region(st, "region", 1, 1));
    }

    private static double region(JSONObject st, String key, int i, double dflt) {
        JSONArray r = st.optJSONArray(key);
        return r == null ? dflt : r.optDouble(i, dflt);
    }

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }

    private void check() {
        if (stopReason != null) throw new Stopped();
        if (!GiftService.ready()) {
            requestStop("无障碍服务断开了");
            throw new Stopped();
        }
        if (cur != null && System.currentTimeMillis() > deadline) {
            throw new Fail("这个平台超过时间上限还没做完，可能卡在某个页面");
        }
    }

    /** Waits about ms (±15 %, so the taps are not machine-regular), stopping at once if asked. */
    private void pause(long ms) {
        long total = (long) (ms * (0.9 + rnd.nextDouble() * 0.25));
        long end = System.currentTimeMillis() + total;
        while (System.currentTimeMillis() < end) {
            if (stopReason != null) throw new Stopped();
            try {
                Thread.sleep(Math.min(100, Math.max(1, end - System.currentTimeMillis())));
            } catch (InterruptedException e) {
                throw new Stopped();
            }
        }
    }

    private void line(String msg) {
        String t = Log.now();
        cur.log.add(t.substring(t.length() - 8) + " " + msg);
        Log.app(s, cur.name + "｜" + msg);
        s.overlay.status(cur.name + "\n" + (msg.length() > 14 ? msg.substring(0, 14) + "…" : msg));
    }

    private void evidence(String tag, String why) {
        try {
            String[] names = Diag.capture(s, f, report.id, cur.id + "-" + (++shotNo) + "-" + tag, why);
            cur.files.addAll(Arrays.asList(names));
            line("已保存当时的屏幕（" + String.join("、", names) + "）");
        } catch (RuntimeException e) {
            Log.app(s, "保存证据失败：" + e);
        }
    }
}
