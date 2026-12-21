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
            "if", "scrollTo", "swipe", "backTo", "note", "stop", "clearPopups"));

    /** Default words of buttons that close an ad or notice (short labels only). */
    /**
     * Never tapped, whatever a rule says: consent, money, downloads (QQ浏览器 12-22: a shifted tap
     * opened another game, whose page then asked to share game data).
     */
    static final String[] NEVER = {"同意", "授权", "允许", "充值", "支付", "购买", "下载", "安装", "开通", "立即前往", "立即体验"};

    /** Words on ad popups that mean "this is an ad, close it" (Back closes them). */
    static final String[] AD_CUES = {"立即前往", "立即下载", "立即体验", "马上下载", "前往下载"};

    static final String[] CLOSERS = {"跳过", "关闭", "我知道了", "知道了", "以后再说", "下次再说", "稍后再说", "暂不",
            "残忍拒绝", "不感兴趣", "取消关注"};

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
    private String lastApp, lastPkg;
    private List<String> lastPkgs = new ArrayList<>();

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
            case "clearPopups":
                what = "关掉弹窗后的「" + spec(st, "t").show() + "」";
                ok = clearPopups(st);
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
            if (st.optBoolean("evidence")) evidence("miss", "没找到 " + what);
            exec(st.optJSONArray("else"));
            return;
        }
        if (st.optBoolean("optional")) {
            line("跳过（没找到 " + what + "）");
            if (st.optBoolean("evidence")) evidence("miss", "没找到 " + what);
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
        lastApp = app;
        lastPkg = pkg;
        lastPkgs = pkgs;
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
        List<String> fg = f.foreground();
        String launcher = fg.isEmpty() ? "" : fg.get(0);
        int pages = st.optInt("pages", 4);
        List<String> moves = new ArrayList<>();
        moves.add("");
        for (int i = 0; i < pages; i++) moves.add("left");
        for (int i = 0; i < pages * 2; i++) moves.add("right");
        for (String move : moves) {
            check();
            if (!move.isEmpty()) swipe(move);
            // the label can belong to a closed folder's preview: the tap then only opens the folder,
            // so tap again (now on the real icon) until the launcher is gone
            for (int k = 0; k < 3; k++) {
                if (!tapIfPresent(icon, 800, false)) break;
                if (leftLauncher(launcher, 4000)) return true;
                line("还在桌面（可能只是点开了文件夹），再点一次");
            }
            if (tapIfPresent(folder, 500, false)) {
                pause(1500);
                for (int k = 0; k < 2; k++) {
                    if (!tapIfPresent(icon, 2500, false)) break;
                    if (leftLauncher(launcher, 4000)) return true;
                }
                s.pressBack();
                pause(800);
            }
        }
        return false;
    }

    private boolean leftLauncher(String launcher, long timeout) {
        long end = System.currentTimeMillis() + timeout;
        while (true) {
            check();
            List<String> fg = f.foreground();
            if (!fg.isEmpty() && !fg.get(0).equals(launcher)) {
                line("已离开桌面（前台：" + fg.get(0) + "）");
                return true;
            }
            if (System.currentTimeMillis() >= end) return false;
            pause(300);
        }
    }

    /**
     * Gets rid of ads and notices until the marker (a word of the page we want) shows: taps a short
     * close word (跳过/关闭/我知道了…), else presses back; reopens the app if back left it.
     */
    private boolean clearPopups(JSONObject st) {
        Finder.Spec marker = spec(st, "t");
        List<String> closers = words(st, "closers", CLOSERS);
        List<String> cues = words(st, "adCues", AD_CUES);
        int max = st.optInt("max", 3);
        pause(st.optLong("timeout", 1500));
        int closed = 0;
        List<Finder.Hit> triedClosers = new ArrayList<>();
        for (int i = 0; i <= max; i++) {
            check();
            // text behind a dimmed popup is still readable, so a visible marker alone does not prove
            // there is no popup: look for close words and ad words first
            List<Finder.Hit> all = f.allWithOcr();
            Finder.Hit close = firstShort(all, closers), ad = firstShort(all, cues);
            boolean seen = !f.filter(all, marker).isEmpty();
            if (close == null && ad == null && seen) {
                if (closed > 0) cur.note("关掉了 " + closed + " 个弹窗");
                return true;
            }
            if (i == max) break;
            closed++;
            boolean triedHere = false;
            if (close != null) {
                for (Finder.Hit t : triedClosers) {
                    if (Math.abs(t.cx() - close.cx()) < 40 && Math.abs(t.cy() - close.cy()) < 40) triedHere = true;
                }
            }
            if (close != null && !triedHere) {
                line("有弹窗，点「" + close.label + "」" + (close.pkg.equals("ocr") ? "（截图识别）" : ""));
                triedClosers.add(close);
                tapAt(close.cx(), close.cy(), close.label);
            } else if (close != null) {
                line("点「" + close.label + "」没反应，按返回关掉");
                s.pressBack();
            } else if (ad != null) {
                line("有广告弹窗（「" + ad.label + "」），按返回关掉");
                s.pressBack();
            } else {
                line("还没到「" + marker.show() + "」，按返回");
                s.pressBack();
            }
            pause(1800);
            if (lastPkg != null && !f.foreground().contains(lastPkg)) {
                line("返回把「" + lastApp + "」退出去了，重新打开");
                triedClosers.clear();
                s.launch(lastApp, lastPkgs, false);
                inFront(lastPkg, 8000);
                pause(3000);
            }
        }
        return false;
    }

    private static List<String> words(JSONObject st, String key, String[] dflt) {
        JSONArray a = st.optJSONArray(key);
        if (a == null) return Arrays.asList(dflt);
        List<String> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) out.add(a.optString(i));
        return out;
    }

    /** A hit that is one of the words, allowing a few extra characters (跳过3, 关闭×) but not sentences. */
    private static Finder.Hit firstShort(List<Finder.Hit> hits, List<String> words) {
        for (Finder.Hit h : hits) {
            for (String w : words) if (h.label.contains(w) && h.label.length() <= w.length() + 3) return h;
        }
        return null;
    }

    /** Looks again until the target stays put (lists and tab rows can still be rearranging). */
    private Finder.Hit settle(Finder.Spec sp, Finder.Hit h) {
        if ("ocr".equals(h.pkg)) return h;
        for (int i = 0; i < 4; i++) {
            pause(350);
            Finder.Hit again = nearest(f.find(sp), h);
            if (again == null) return h;
            int tol = Math.max(8, h.h() / 3);
            if (Math.abs(again.cx() - h.cx()) <= tol && Math.abs(again.cy() - h.cy()) <= tol) return again;
            line("「" + h.label + "」还在移动（" + h.cx() + "," + h.cy() + " → " + again.cx() + "," + again.cy() + "），等它停下");
            h = again;
        }
        return h;
    }

    private static Finder.Hit nearest(List<Finder.Hit> hits, Finder.Hit to) {
        Finder.Hit best = null;
        long bd = Long.MAX_VALUE;
        for (Finder.Hit x : hits) {
            if (!x.label.equals(to.label)) continue;
            long d = (long) (x.cx() - to.cx()) * (x.cx() - to.cx()) + (long) (x.cy() - to.cy()) * (x.cy() - to.cy());
            if (d < bd) {
                bd = d;
                best = x;
            }
        }
        if (best == null && !hits.isEmpty()) best = hits.get(0);
        return best;
    }

    private boolean tap(JSONObject st) {
        Finder.Spec tsp = spec(st, "t");
        Finder.Hit h = waitFirst(tsp, st.optLong("timeout", 5000));
        if (h == null) return false;
        h = settle(tsp, h);
        if ("ocr".equals(h.pkg)) line("（截图识别到「" + h.label + "」）");
        int x = h.cx() + (int) Math.round(st.optDouble("dx", 0) * h.h());
        int y = h.cy() + (int) Math.round(st.optDouble("dy", 0) * h.h());
        tapHit(h, x, y);
        pause(st.optLong("after", 1500));
        return true;
    }

    private boolean tapRow(JSONObject st) {
        Finder.Spec row = spec(st, "row");
        Finder.Spec btn = new Finder.Spec(st.optString("btn"), st.optBoolean("btnExact", true), 0, 1);
        long start = System.currentTimeMillis(), end = start + st.optLong("timeout", 3000), lastOcr = 0;
        Finder.Hit prev = null;
        int settleTries = 0;
        while (true) {
            check();
            List<Finder.Hit> all = f.all();
            Finder.Hit[] pair = pair(all, row, btn);
            long now = System.currentTimeMillis();
            // the row can be readable while its button is not (心悦俱乐部: 去领取 is only on the picture)
            if (pair == null && (now >= end || (now - start >= 1200 && now - lastOcr >= 2500))) {
                all.addAll(f.ocrHits());
                lastOcr = System.currentTimeMillis();
                pair = pair(all, row, btn);
            }
            if (pair != null) {
                Finder.Hit best = pair[1];
                int tol = Math.max(8, best.h() / 3);
                if (!"ocr".equals(best.pkg) && settleTries < 4 && (prev == null
                        || Math.abs(prev.cx() - best.cx()) > tol || Math.abs(prev.cy() - best.cy()) > tol)) {
                    settleTries++;
                    prev = best;   // look once more before tapping: the list may still be moving
                    pause(350);
                    continue;
                }
                line("「" + pair[0].label + "」那一行：");
                tapHit(best, best.cx(), best.cy());
                pause(st.optLong("after", 1800));
                return true;
            }
            if (System.currentTimeMillis() >= end) return false;
            pause(400);
        }
    }

    /** The button closest to being on the same line as the row text: {row, button} or null. */
    private Finder.Hit[] pair(List<Finder.Hit> all, Finder.Spec row, Finder.Spec btn) {
        float minTol = 28 * s.density();
        Finder.Hit[] best = null;
        long bestScore = Long.MAX_VALUE;
        List<Finder.Hit> btns = f.filter(all, btn);
        for (Finder.Hit r : f.filter(all, row)) {
            float tol = Math.max(Math.min(r.h() * 1.6f, 3 * minTol), minTol);
            for (Finder.Hit b : btns) {
                int dy = Math.abs(b.cy() - r.cy());
                if (dy > tol) continue;
                long score = dy * 10000L + Math.abs(b.cx() - r.cx());
                if (score < bestScore) {
                    bestScore = score;
                    best = new Finder.Hit[]{r, b};
                }
            }
        }
        return best;
    }

    private List<Finder.Hit> anchors(List<Finder.Hit> all, Finder.Spec anchor, Finder.Spec ref, double tol) {
        List<Finder.Hit> found = f.filter(all, anchor);
        if (ref == null) return found;
        List<Finder.Hit> refs = f.filter(all, ref), kept = new ArrayList<>();
        for (Finder.Hit a : found) {
            for (Finder.Hit r : refs) {
                if (Math.abs(a.cy() - r.cy()) <= r.h() * tol) {
                    kept.add(a);
                    break;
                }
            }
        }
        return kept;
    }

    private boolean tapNear(JSONObject st) {
        Finder.Spec anchor = spec(st, "anchor");
        Finder.Spec ref = st.has("sameRowAs")
                ? new Finder.Spec(st.optString("sameRowAs"), st.optBoolean("refExact", true), 0, 1) : null;
        double tol = st.optDouble("rowTol", 4);
        long start = System.currentTimeMillis(), end = start + st.optLong("timeout", 3000), lastOcr = 0;
        while (true) {
            check();
            List<Finder.Hit> all = f.all();
            List<Finder.Hit> anchors = anchors(all, anchor, ref, tol);
            long now = System.currentTimeMillis();
            if (anchors.isEmpty() && (now >= end || (now - start >= 1200 && now - lastOcr >= 2500))) {
                all.addAll(f.ocrHits());
                lastOcr = System.currentTimeMillis();
                anchors = anchors(all, anchor, ref, tol);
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
        Map<String, Integer> rows = new HashMap<>();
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
            String row = rowText(h);
            String rk = row + "@" + key(h);
            if (rows.containsKey(rk)) {
                line("「" + h.label + "」（" + row + "）点过一次还在原处，不再点");
                seen.put(key(h), 1);
                guard = true;
                i--;
                if (rows.size() > max) break;
                continue;
            }
            rows.put(rk, 1);
            line("这一行：" + (row.isEmpty() ? "（没读到行文字）" : row));
            tapHit(h, h.cx(), h.cy());
            count++;
            pause(st.optLong("after", 1500));
            exec(st.optJSONArray("each"));
        }
        if (st.has("report")) cur.note(st.optString("report").replace("{n}", String.valueOf(count)));
        line("「" + sp.show() + "」共点了 " + count + " 次");
        return true;
    }

    private Finder.Hit firstUnseen(Finder.Spec sp, Map<String, Integer> seen, boolean guard) {
        for (Finder.Hit h : f.findAny(sp)) {
            if (!guard || !seen.containsKey(key(h))) return h;
        }
        return null;
    }

    private static String key(Finder.Hit h) { return h.label + "@" + (h.cy() / Math.max(8, h.h())); }

    /** The other text on the same line as a button, e.g. 「今日签到 +10」 for its 领取. */
    private String rowText(Finder.Hit b) {
        StringBuilder sb = new StringBuilder();
        List<Finder.Hit> all = "ocr".equals(b.pkg) ? f.ocrHits() : f.all();
        for (Finder.Hit x : all) {
            if (x == b || x.label.equals(b.label) && Math.abs(x.cx() - b.cx()) < 4) continue;
            if (Math.abs(x.cy() - b.cy()) <= Math.max(b.h(), x.h()) * 0.6 && x.cx() < b.cx()) {
                if (sb.length() > 0) sb.append(' ');
                sb.append(x.label.length() > 16 ? x.label.substring(0, 16) : x.label);
            }
        }
        return sb.toString();
    }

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

    private boolean tapIfPresent(Finder.Spec sp, long timeout) { return tapIfPresent(sp, timeout, true); }

    private boolean tapIfPresent(Finder.Spec sp, long timeout, boolean ocr) {
        Finder.Hit h = waitFirst(sp, timeout, ocr);
        if (h == null) return false;
        tapAt(h.cx(), h.cy(), h.label);
        return true;
    }

    private Finder.Hit waitFirst(Finder.Spec sp, long timeout) { return waitFirst(sp, timeout, true); }

    /**
     * Accessibility text first, polled every 0.4 s. If it has nothing, the screenshot is read too:
     * after 1.2 s, then every 2.5 s, and once more at the end (the result is cached until the next action).
     */
    private Finder.Hit waitFirst(Finder.Spec sp, long timeout, boolean ocr) {
        long start = System.currentTimeMillis(), end = start + timeout, lastOcr = 0;
        while (true) {
            check();
            List<Finder.Hit> hits = f.find(sp);
            if (!hits.isEmpty()) return hits.get(0);
            long now = System.currentTimeMillis();
            if (ocr && (now >= end || (now - start >= 1200 && now - lastOcr >= 2500))) {
                hits = f.filter(f.ocrHits(), sp);
                lastOcr = System.currentTimeMillis();
                if (!hits.isEmpty()) return hits.get(0);
            }
            if (System.currentTimeMillis() >= end) return null;
            pause(400);
        }
    }

    /** A message banner (微信, QQ …) over the target would take the tap: wait for it to go, at most 8 s. */
    private void waitForBanner(int x, int y) {
        if (!s.bannerAt(x, y)) return;
        line("有消息横幅挡住了要点的位置，等它消失");
        long end = System.currentTimeMillis() + 8000;
        while (System.currentTimeMillis() < end && s.bannerAt(x, y)) pause(400);
        pause(300);
    }

    private static String forbidden(String label) {
        for (String w : NEVER) if (label.contains(w)) return w;
        return null;
    }

    /** Taps a piece of text that was found on screen: refused if it is consent/money/download. */
    private void tapHit(Finder.Hit h, int x, int y) {
        String bad = forbidden(h.label);
        if (bad != null) throw new Fail("为了安全没有点「" + h.label + "」（含「" + bad + "」）");
        tapAt(x, y, h.label);
    }

    private void tapAt(int x, int y, String label) {
        waitForBanner(x, y);
        String l = label.length() > 16 ? label.substring(0, 16) + "…" : label;
        line("点「" + l + "」 @" + x + "," + y);
        if (!s.tap(x, y)) line("⚠ 点击手势没有发出去（系统拒绝），重试一次");
        else return;
        pause(500);
        if (!s.tap(x, y)) throw new Fail("系统不让点屏幕（无障碍手势被拒绝），请在体检里检查无障碍是否开着");
    }

    private void swipe(String dir) {
        String before = signature();
        doSwipe(dir);
        String after = signature();
        line("滑动 " + dir + (!before.isEmpty() && before.equals(after) ? "（页面没动，可能到头了或滑不动）" : ""));
        pause(200);
    }

    /** Accessibility text on screen with positions; empty when the app exposes none. */
    private String signature() {
        StringBuilder b = new StringBuilder();
        for (Finder.Hit h : f.all()) b.append(h.label).append(h.cy()).append(';');
        return b.toString();
    }

    private void doSwipe(String dir) {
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
