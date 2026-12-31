package com.siyuan.giftclaim;

import android.content.Intent;
import android.graphics.Rect;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.function.Function;

/**
 * Runs the steps in rules.json for each chosen platform, one after another.
 * A required step that cannot be done ends that platform with a clear reason and saves the
 * screen as evidence; the next platform still runs. See docs/RULES.md for every step type.
 */
final class Engine extends Thread {
    static final Set<String> OPS = new HashSet<>(Arrays.asList(
            "launch", "desktop", "home", "back", "wait", "tap", "tapRow", "tapNear", "tapAll",
            "if", "scrollTo", "swipe", "backTo", "note", "stop", "clearPopups", "tapSeq", "tasks"));

    /**
     * Never tapped, whatever a rule says: consent, money, downloads (QQ浏览器 12-22: a shifted tap
     * opened another game, whose page then asked to share game data).
     */
    static final String[] NEVER = {"同意", "授权", "允许", "充值", "支付", "购买", "下载", "安装", "开通", "兑换", "立即前往", "立即体验"};

    /** Words on ad popups that mean "this is an ad, close it" (Back closes them). */
    static final String[] AD_CUES = {"立即前往", "立即下载", "立即体验", "马上下载", "前往下载"};

    /** The page says it is still working: never give up early while one of these shows. */
    static final String[] BUSY = {"加载中", "正在加载", "领取中", "请稍后", "请稍候"};

    /** Default words of buttons that close an ad or notice (short labels only). */
    static final String[] CLOSERS = {"跳过", "关闭", "我知道了", "知道了", "以后再说", "下次再说", "稍后再说", "暂不",
            "残忍拒绝", "不感兴趣", "取消关注", "收下啦"};

    /** Buttons that lead through a new-feature guide; Back does not close it (掌上道聚城 12-23). */
    static final String[] NEXTS = {"下一步", "下步"};   // OCR sometimes loses the 一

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
    private Set<String> seenNow = new HashSet<>(), seenBefore = new HashSet<>();   // screen words now / before the last action
    private int seenActions, settledActions = -1;
    private long settledAt;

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
            rest();
        }
    }

    /** Back to the resting state, whatever ended the run. Only then may the next run start. */
    private void rest() {
        if (!running) return;
        s.work(false);
        f.dropAll();
        Finder.release();
        Runtime.getRuntime().gc();      // once: the pictures of a whole run are free now, give the memory back
        running = false;
    }

    private void body() {
        Rules rules = Rules.load(s);
        report = RunReport.begin(s, trigger, rules);
        Log.app(s, "开始运行（" + trigger + "）：" + ids + "，规则 " + report.rules);
        s.work(true);
        s.closeShade();
        new Thread(() -> { if (running) Finder.ocr(s); }, "ocr-preload").start();   // the first look should not wait for the models
        s.overlay.show(() -> requestStop("点了停止"));
        try {
            List<JSONObject> chosen = new ArrayList<>();
            for (JSONObject p : rules.platforms()) if (ids.contains(p.optString("id"))) chosen.add(p);
            int n = 0;
            for (JSONObject p : chosen) {
                if (stopReason != null) break;
                n++;
                if (!platform(p, n + "/" + chosen.size())) break;
            }
            // what did not work out gets one more try: by then a slow server or a one-time popup is often gone
            for (int i = 0; i < chosen.size() && stopReason == null; i++) {
                RunReport.Platform first = report.platforms.get(i);
                boolean bad = RunReport.FAIL.equals(first.status) || RunReport.WARN.equals(first.status);
                if (!bad || notInstalled.contains(first.id) || upToUser.contains(first.id) || !chosen.get(i).optBoolean("retry", true)) continue;
                boolean go = platform(chosen.get(i), "补一次");
                RunReport.Platform second = report.platforms.remove(report.platforms.size() - 1);
                first.log.add("—— 没成功，自动补跑一次 ——");
                first.log.addAll(second.log);
                first.files.addAll(second.files);
                first.ms += second.ms;
                first.status = second.status;
                first.error = second.error;
                first.notes.clear();
                first.notes.addAll(second.notes);
                first.note("自动补跑了一次");
                if (!go) break;
            }
        } finally {
            report.stop = stopReason == null ? "" : stopReason;
            report.end = System.currentTimeMillis();
            s.overlay.hide();
            RunReport.save(s, report);
            Diag.prune(s);
            Prefs.of(s).edit().putString(Prefs.LAST_DAY, Prefs.today()).apply();
            rest();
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

    private final Set<String> notInstalled = new HashSet<>();
    /** Only the user can go on here (a consent they did not give): running it again would only ask again. */
    private final Set<String> upToUser = new HashSet<>();

    /** Runs one platform into a new entry of the report; false when the user stopped. */
    private boolean platform(JSONObject p, String count) {
        cur = new RunReport.Platform();
        cur.id = p.optString("id");
        cur.name = p.optString("name");
        report.platforms.add(cur);
        adTaps = 0;
        adBacksDone = 0;
        coveredSince = 0;
        adSaved = false;
        lastPkg = null;
        choice = null;
        asked.clear();
        platformAsk = p.optJSONObject("ask");
        s.overlay.status(count + " " + cur.name);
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
            // the user stops when something is stuck: keep the screen, so no screenshot by hand is needed
            if (GiftService.ready()) evidence("stopped", "运行中被停止：" + stopReason);
            return false;
        } catch (RuntimeException e) {
            cur.status = RunReport.FAIL;
            cur.error = "程序出错：" + e;
            line("❌ 程序出错：" + android.util.Log.getStackTraceString(e));
            evidence("crash", String.valueOf(e));
        } finally {
            cur.ms = System.currentTimeMillis() - t0;
            Log.app(s, cur.name + " → " + cur.status + " " + String.join("；", cur.notes) + " " + cur.error);
        }
        return true;
    }

    // ------------------------------------------------------------------ ads and loading layers, at any step

    private int adTaps, adBacksDone;
    private long coveredSince;
    private boolean adSaved, loadingSaid;

    /**
     * Called whenever a step does not find what it looks for: is something lying over the page? 1: an ad was closed,
     * look again. 2: the page is still loading (grey layer, nothing on it), wait and tap nothing. 0: neither.
     */
    private int guard(List<Finder.Hit> all) {
        if (ask(platformAsk, all)) {            // 福利站 选择区服角色 has a × like an ad (12-31)
            f.forgetPicture();
            coveredSince = 0;
            return 1;
        }
        long now = System.currentTimeMillis();
        if (!f.covered()) {
            coveredSince = 0;
            loadingSaid = false;
            return 0;
        }
        if (coveredSince == 0) coveredSince = now;
        Finder.Hit ad = firstShort(all, Arrays.asList(AD_CUES));
        if (ad == null && now - coveredSince < 1200) return 2;      // a window we want may still be opening
        int[] x = adTaps < 8 ? f.closeMark() : null;
        if (x != null) {
            adTaps++;
            if (!adSaved) {
                adSaved = true;
                evidence("ad", "弹出了广告");
                cur.note("关掉了中途弹出的广告");
            }
            line("有广告盖着，点叉号关掉");
            tapAt(x[0], x[1], "叉号");
            pause(900);
            f.forgetPicture();
            coveredSince = 0;
            chooseAgain();
            return 1;
        }
        if (f.dimmed() || busyWord(all) != null) {
            if (now - coveredSince > 45000) return 0;               // it hangs: let the step decide
            if (!loadingSaid) line("页面变暗，还在加载，等它加载完");
            loadingSaid = true;
            return 2;
        }
        // an ad whose × is off the screen; in a mini program Back would close the whole program
        if (ad != null && adBacksDone < 3 && !f.foreground().contains("com.tencent.mm")) {
            adBacksDone++;
            line("有广告（「" + ad.label + "」），没找到叉号，按返回关掉");
            s.pressBack();
            pause(1200);
            f.forgetPicture();
            coveredSince = 0;
            chooseAgain();
            return 1;
        }
        return 0;
    }

    /** The last tap of a rule marked "sticky": it chose something on a page that stays open (a tab, a game). */
    private JSONObject choice;

    /**
     * QQ浏览器 12-29: an ad came up right after 火影忍者 was chosen, the window went from landscape to portrait
     * and was back at the first game. After closing an ad such a choice is made once more.
     */
    private void chooseAgain() {
        JSONObject st = choice;
        if (st == null) return;
        choice = null;                      // not again from inside this very tap
        line("广告可能打断了刚才的选择，再选一次「" + spec(st, "t").show() + "」");
        int outer = uncovers;
        tap(st);
        uncovers = outer;
        f.forgetPicture();
    }

    private final Set<String> asked = new HashSet<>();

    /**
     * The app asks for a consent (掌上道聚城 角色绑定授权, 12-29). That is the user's to give, never ours: say so on the
     * strip, vibrate, and wait until the window is gone. True when it was; ends this platform when it stays.
     */
    private boolean askUser(JSONObject st, List<Finder.Hit> all) {
        return ask(st == null ? null : st.optJSONObject("ask"), all);
    }

    /** The "ask" of the whole platform: such a window can come up at any step and must not be closed as an ad. */
    private JSONObject platformAsk;

    private boolean ask(JSONObject ask, List<Finder.Hit> all) {
        if (ask == null) return false;
        Finder.Spec sp = spec(ask, "exists");
        if (first(f.filter(all, sp)) == null) return false;
        String msg = ask.optString("msg", "需要你在屏幕上确认一下");
        long wait = ask.optLong("wait", 90000), start = System.currentTimeMillis();
        if (asked.add(sp.show())) {
            line("⏸ " + msg + "（这一步只能你自己决定，我等你 " + wait / 1000 + " 秒）");
            evidence("ask", msg);
            try {
                long buzz = 0;
                int gone = 0;
                while (System.currentTimeMillis() - start < wait) {
                    check();
                    long now = System.currentTimeMillis();
                    s.overlay.alert(msg + "\n还等 " + (wait - (now - start)) / 1000 + " 秒");
                    if (now - buzz > 15000) {
                        buzz = now;
                        s.buzz();
                    }
                    pause(700);
                    List<Finder.Hit> look = f.all();
                    if (first(f.filter(look, sp)) == null) look.addAll(f.ocrHits(300));
                    gone = first(f.filter(look, sp)) == null ? gone + 1 : 0;
                    if (gone < 2) continue;         // two looks: it may only be redrawn
                    line("窗口已经关掉了，继续");
                    s.actions++;                    // the user's own tap: the page needs its time again
                    s.actionAt = System.currentTimeMillis();
                    s.actionWasSwipe = false;
                    return true;
                }
            } finally {
                deadline += System.currentTimeMillis() - start;
                s.overlay.alert(null);
            }
        }
        upToUser.add(cur.id);
        String why = ask.optString("fail", msg + "，没等到你确认，先跳过");
        line("⚠ " + why);
        cur.warn(why);
        throw new Done();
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
                choice = null;              // another page now: choosing again there opened the wrong one (emulator 12-31)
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
                boolean yes = waitFirst(sp, st.optLong("timeout", 0), true, st) != null;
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
            case "tapSeq":
                what = "「" + st.optJSONArray("ts") + "」";
                ok = tapSeq(st);
                break;
            case "tasks":
                what = "活跃度 " + st.optInt("goal", 100);
                ok = tasks(st);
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
        if (st.optBoolean("evidence", !level.equals("ok"))) evidence(level, msg);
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
            notInstalled.add(cur.id);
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
        // One press shows the page the desktop was left on, which is most often the right one (12-30). Only when the
        // icon is not there a second press goes to the main page, and the pages are looked through from it.
        String from = String.valueOf(f.foreground());
        s.pressHome();
        for (int i = 0; i < 8 && from.equals(String.valueOf(f.foreground())); i++) pause(200);
        pause(400);
        List<String> fg = f.foreground();
        String launcher = fg.isEmpty() ? "" : fg.get(0);
        int pages = st.optInt("pages", 4);
        List<String> moves = new ArrayList<>();
        moves.add("");
        moves.add("home");
        for (int i = 0; i < pages; i++) moves.add("left");
        for (int i = 0; i < pages * 2; i++) moves.add("right");
        for (String move : moves) {
            check();
            if (move.equals("home")) {
                line("这一页没有「" + icon.show() + "」，回桌面首页找");
                s.pressHome();
                pause(900);
            } else if (!move.isEmpty()) {
                swipe(move);
            }
            // the label can belong to a closed folder's preview: the tap then only opens the folder,
            // so tap again (now on the real icon) until the launcher is gone
            for (int k = 0; k < 3; k++) {
                Finder.Hit h = waitFirst(icon, move.isEmpty() ? 800 : 200, false, null);   // the launcher's own text
                if (h == null) break;
                h = settle(all -> first(f.filter(all, icon)), h);       // the desktop may still be sliding in
                tapAt(h.cx(), h.cy(), h.label);
                if (leftLauncher(launcher, 4000, icon, h)) return true;
                line("还在桌面（可能只是点开了文件夹），再点一次");
            }
            if (tapIfPresent(folder, 0, false)) {
                pause(900);
                for (int k = 0; k < 2; k++) {
                    if (!tapIfPresent(icon, 1500, false)) break;
                    if (leftLauncher(launcher, 4000, null, null)) return true;
                }
                s.pressBack();
                pause(800);
            }
        }
        return false;
    }

    /** Also gives up at once when the tapped icon has moved: the tap only opened its folder. */
    private boolean leftLauncher(String launcher, long timeout, Finder.Spec icon, Finder.Hit tapped) {
        long start = System.currentTimeMillis(), end = start + timeout;
        while (true) {
            check();
            List<String> fg = f.foreground();
            if (!fg.isEmpty() && !fg.get(0).equals(launcher)) {
                line("已离开桌面（前台：" + fg.get(0) + "）");
                return true;
            }
            if (icon != null && System.currentTimeMillis() - start > 700) {
                List<Finder.Hit> now = f.find(icon);
                if (!now.isEmpty() && (Math.abs(now.get(0).cx() - tapped.cx()) > 40
                        || Math.abs(now.get(0).cy() - tapped.cy()) > 40)) return false;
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
        long grace = st.optLong("timeout", 9000);     // how long a page may take to show anything we know
        long calm = st.optLong("calm", 800);          // the page must stay free of popups this long
        int closed = 0;
        List<Finder.Hit> triedClosers = new ArrayList<>();
        boolean rings = st.optBoolean("ring", true);
        List<String> nexts = words(st, "nexts", NEXTS);
        int ringTaps = 0, adBacks = 0, nextTaps = 0;
        boolean stuckSaved = false;
        long closerAt = 0;
        long since = System.currentTimeMillis(), clearSince = 0;
        final long began = since;
        long dimSince = 0, dimBackAt = 0;
        boolean busySaid = false;
        // a tab label of the page below: shaded, it proves that a popup lies over the page, whatever it shows
        Finder.Spec behind = st.has("behind") ? new Finder.Spec(st.optString("behind"), true, 0.85f, 1) : null;
        long shadeSince = 0;
        int shadeBacks = 0;
        long still = st.optLong("still", 0);          // a page that shows the same for so long is not loading any more
        Set<String> was = null;
        long wasAt = 0;
        int wasActions = -1;
        while (true) {
            check();
            // text behind a dimmed popup is still readable, so a visible marker alone does not prove
            // there is no popup: look for close words and ad words first
            List<Finder.Hit> all = f.all();
            all.removeIf(f::pageSized);
            all.addAll(f.ocrHits(250));
            Set<String> words = see(all);
            Finder.Hit close = firstShort(all, closers), ad = firstShort(all, cues);
            long now = System.currentTimeMillis();
            if (was == null || wasActions != s.actions || alike(was, words) < 0.8) {
                was = words;
                wasAt = now;
                wasActions = s.actions;
            }
            Finder.Hit next = close == null ? firstShort(all, nexts) : null;
            if (next != null && nextTaps < 8) {
                // each page of the guide may have the button in the same place, so the same spot is tapped again
                nextTaps++;
                clearSince = 0;
                line("有新手引导，点「" + next.label + "」" + (next.pkg.equals("ocr") ? "（截图识别）" : ""));
                if (nextTaps == 1) cur.note("点掉了新手引导");
                tapAt(next.cx(), next.cy(), next.label);
                pause(1500);
                since = System.currentTimeMillis();
                continue;
            }
            if (close == null && ad == null) {
                // Back on a page that is still loading only loses it (掌上道聚城 12-24), so wait instead
                String busy = busyWord(all);
                if (busy != null && now - began < 60000) {
                    if (!busySaid) line("页面显示「" + busy + "」，继续等");
                    busySaid = true;
                    clearSince = 0;
                    since = now;
                    pause(400);
                    continue;
                }
                if (!f.dimmed()) {
                    dimSince = 0;
                } else {
                    if (dimSince == 0) {
                        dimSince = now;
                        line("页面发灰，弹窗还没加载出来");
                    }
                    int[] x = dimBackAt == 0 && ringTaps < 3 ? f.closeMark() : null;
                    if (x != null) {        // its picture is missing, its × is already there (心悦 12-28)
                        ringTaps++;
                        closed++;
                        line("弹窗还没加载完，叉号已经有了，直接点叉号");
                        tapAt(x[0], x[1], "叉号");
                        pause(1000);
                        since = System.currentTimeMillis();
                        continue;
                    }
                    if (dimBackAt == 0 ? now - dimSince < 3000 : now - dimBackAt < 1000) {
                        clearSince = 0;
                        since = now;
                        pause(400);
                        continue;
                    }
                    if (dimBackAt == 0) {
                        evidence("dim", "页面发灰，弹窗还没加载出来");
                        line("不等它了，直接按返回关掉");
                        s.pressBack();
                        pause(900);
                        reopenIfLeft(triedClosers);
                        dimBackAt = System.currentTimeMillis();
                        continue;
                    }
                    // still grey after Back: go on, the next tap on the grey layer usually closes it
                }
            }
            // a × counts only when something lies over the page or an ad word shows
            int[] ring = close == null && next == null && ringTaps < 4 && (f.covered() || rings && ad != null) ? f.closeMark() : null;
            Finder.Hit under = behind == null || close != null || ad != null || ring != null || next != null || shadeBacks >= 4
                    ? null : first(f.filter(all, behind));
            if (under != null && f.shaded(under)) {
                clearSince = 0;
                if (shadeSince == 0) shadeSince = now;
                if (now - shadeSince >= 1000) {
                    if (shadeBacks++ == 0) evidence("cover", "有大图弹窗盖着页面，没有看到关闭按钮");
                    line("有大图弹窗盖着页面，按返回关掉");
                    closed++;
                    s.pressBack();
                    pause(1000);
                    reopenIfLeft(triedClosers);
                    shadeSince = 0;
                    since = System.currentTimeMillis();
                } else {
                    pause(300);
                }
                continue;
            }
            shadeSince = 0;
            if (close == null && ad == null && ring == null && next == null) {
                if (!f.filter(all, marker).isEmpty()) {
                    if (clearSince == 0) clearSince = now;
                    if (now - clearSince >= calm) {
                        if (closed > 0) cur.note("关掉了 " + closed + " 个弹窗");
                        return true;
                    }
                    pause(250);
                    continue;
                }
                clearSince = 0;
                if (now - since < grace && (still == 0 || words.size() < 5 || now - wasAt < still)) {
                    pause(250);
                    continue;
                }
            }
            clearSince = 0;
            boolean triedHere = false;
            if (close != null) {
                for (Finder.Hit t : triedClosers) {
                    if (Math.abs(t.cx() - close.cx()) < 40 && Math.abs(t.cy() - close.cy()) < 40) triedHere = true;
                }
            }
            if (triedHere && now - closerAt < 4000) {
                pause(300);      // it was tapped a moment ago: give the page time to go away
                continue;
            }
            if (closed >= max) return false;
            closed++;
            if (close != null && !triedHere) {
                closerAt = now;
                line("有弹窗，点「" + close.label + "」" + (close.pkg.equals("ocr") ? "（截图识别）" : ""));
                triedClosers.add(close);
                tapAt(close.cx(), close.cy(), close.label);
            } else if (close != null) {
                line("点「" + close.label + "」没反应，按返回关掉");
                s.pressBack();
            } else if (ring != null) {
                ringTaps++;
                line("有广告弹窗，点叉号关掉");
                tapAt(ring[0], ring[1], "叉号");
            } else if (ad != null) {
                line("有广告弹窗（「" + ad.label + "」），没找到叉号，按返回关掉");
                if (++adBacks == 3) evidence("popup", "按了两次返回还关不掉这个弹窗");
                s.pressBack();
            } else {
                line("还没到「" + marker.show() + "」，按返回");
                if (!stuckSaved) {
                    stuckSaved = true;       // something unknown is in the way: show what it was
                    evidence("stuck", "等不到「" + marker.show() + "」");
                }
                s.pressBack();
            }
            pause(1500);
            reopenIfLeft(triedClosers);
            since = System.currentTimeMillis();
        }
    }

    private void reopenIfLeft(List<Finder.Hit> triedClosers) {
        if (lastPkg == null || f.foreground().contains(lastPkg)) return;
        line("返回把「" + lastApp + "」退出去了，重新打开");
        triedClosers.clear();
        s.launch(lastApp, lastPkgs, false);
        inFront(lastPkg, 8000);
        pause(1000);
    }

    /** The label that says the page is still working, or null. */
    private static String busyWord(List<Finder.Hit> hits) {
        // short labels only: 「礼包领取中」 is a progress text, 「…特权福利限时领取中」 is an ad line
        for (Finder.Hit h : hits) {
            for (String b : BUSY) if (h.label.contains(b) && h.label.length() <= b.length() + 8) return h.label;
        }
        return null;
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

    /**
     * Looks again until the target stays put (lists and tab rows can still be rearranging). Shortly after
     * a tap the page is likely still moving, and the text tree lags behind the picture, so it then has to
     * hold still for three looks (about 0.8 s); otherwise one more look is enough.
     */
    private Finder.Hit settle(Function<List<Finder.Hit>, Finder.Hit> again, Finder.Hit h) {
        // what counts for a hit from the picture is when it was taken: on a slow device it is read seconds later, and
        // the row may have moved since (emulator 01-01: the tap hit 异人之下)
        boolean recent = System.currentTimeMillis() - s.actionAt < 4000
                || "ocr".equals(h.pkg) && f.shotAt() - s.actionAt < 2500;
        // the picture shows a new button before the text tree does, so a hit from the picture needs this too
        if ("ocr".equals(h.pkg) && !recent) return h;
        int same = 0;
        for (int i = 0; i < 8; i++) {
            pause(280);
            Finder.Hit x = again.apply(f.all());
            if (x == null && "ocr".equals(h.pkg)) x = again.apply(f.ocrHits(0));
            if (x == null) return h;
            boolean picture = "ocr".equals(x.pkg);
            int tol = Math.max(picture != "ocr".equals(h.pkg) ? 24 : 8, h.h() / 3);
            boolean moved = Math.abs(x.cx() - h.cx()) > tol || Math.abs(x.cy() - h.cy()) > tol;
            if (moved) line("「" + h.label + "」还在移动（" + h.cx() + "," + h.cy() + " → " + x.cx() + "," + x.cy() + "），等它停下");
            h = x;
            same = moved ? 0 : same + 1;
            if (same >= (!recent ? 1 : picture ? 2 : 3)) return h;   // one look at the picture takes longer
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

    private int uncovers;

    /**
     * Just before a tap: text under an ad or a grey loading layer can still be read, but the tap would hit what lies
     * on top (emulator 12-29: 去领取 behind an ad opened the ad). Closes the ad or waits for the page; true: look again.
     */
    private boolean uncover(Finder.Hit h, JSONObject st) {
        if (!st.optBoolean("guard", true) || uncovers >= 4) return false;
        f.peek();
        if (!f.buried(h)) return false;
        long end = System.currentTimeMillis() + 46000;
        while (System.currentTimeMillis() < end) {
            check();
            List<Finder.Hit> all = f.all();
            all.addAll(f.ocrHits(0));
            int over = guard(all);
            if (over == 0) {
                if (f.covered()) return false;      // something unknown: go on as before
                break;
            }
            if (over == 1) break;
            pause(400);
        }
        uncovers++;
        line("「" + h.label + "」刚才被盖住了，重新找一遍再点");
        return true;
    }

    private boolean tap(JSONObject st) {
        uncovers = 0;
        return tapOpen(st);
    }

    private boolean tapOpen(JSONObject st) {
        Finder.Spec tsp = spec(st, "t");
        Finder.Hit h = waitFirst(tsp, st.optLong("timeout", 5000), true, st);
        if (h == null) return false;
        final Finder.Hit first = h;
        int again = st.optInt("again", 0);     // tap at once, and once more if the button is still there afterwards
        if (again == 0) h = settle(all -> nearest(f.filter(all, tsp), first), h);
        if (uncover(h, st)) return tapOpen(st);
        if (st.optBoolean("unlessFirst") && firstOfRow(h)) {
            line("「" + h.label + "」排在第一个，本来就选中了，不用点");
            choice = st.optBoolean("sticky") ? st : null;
            return true;
        }
        if ("ocr".equals(h.pkg)) line("（截图识别到「" + h.label + "」）");
        int x = h.cx() + (int) Math.round(st.optDouble("dx", 0) * h.h());
        int y = h.cy() + (int) Math.round(st.optDouble("dy", 0) * h.h());
        tapHit(h, x, y);
        choice = st.optBoolean("sticky") ? st : null;
        pause(st.optLong("after", 1500));
        for (int k = 0; k < again; k++) {
            check();
            List<Finder.Hit> all = f.all();
            all.addAll(f.ocrHits(300));
            see(all);
            Finder.Hit left = nearest(f.filter(all, tsp), h);
            if (left == null) break;
            line("「" + left.label + "」还在，再点一次");
            tapHit(left, left.cx(), left.cy());
            pause(st.optLong("after", 1500));
        }
        return true;
    }

    /**
     * Taps several labels one after the other from a single reading of the screen (the tabs at the bottom of a
     * mini program stay where they are), without waiting for the pages in between.
     */
    /** Nothing readable to the left of it on its line. */
    private boolean firstOfRow(Finder.Hit h) {
        for (Finder.Hit x : f.all()) {
            if (Math.abs(x.cy() - h.cy()) < h.h() * 0.7f && x.h() < h.h() * 2 && x.cx() < h.r.left) return false;
        }
        for (Finder.Hit x : f.ocrHits(1500)) {
            if (Math.abs(x.cy() - h.cy()) < h.h() * 0.7f && x.label.length() > 1 && x.cx() < h.r.left) return false;
        }
        return true;
    }

    private boolean tapSeq(JSONObject st) {
        JSONArray ts = st.optJSONArray("ts");
        if (ts == null || ts.length() == 0) throw new Fail("规则缺少 ts");
        List<Finder.Hit> hits = seek(all -> {
            List<Finder.Hit> out = new ArrayList<>();
            for (int i = 0; i < ts.length(); i++) {
                List<Finder.Hit> x = f.filter(all, new Finder.Spec(ts.optString(i), true,
                        (float) region(st, "region", 0, 0), (float) region(st, "region", 1, 1)));
                if (x.isEmpty()) return null;
                out.add(x.get(0));
            }
            return out;
        }, st.optLong("timeout", 5000), true, st);
        if (hits == null) return false;
        for (Finder.Hit h : hits) {
            check();
            tapHit(h, h.cx(), h.cy());
            pause(st.optLong("gap", 800));
        }
        return true;
    }

    /**
     * Works the list of daily tasks until the activity score reaches its goal. Every round reads the screen and does
     * the one thing it calls for: opens the wanted tasks and leaves at once, takes 领取, looks further down.
     * Nothing is ticked off by assumption: a visit counts when the list shows it, the end is the score itself
     * (12-26: a tap that opened nothing was taken for a visit and the run stopped at 80).
     */
    private boolean tasks(JSONObject st) {
        JSONArray rows = st.optJSONArray("rows");
        if (rows == null || rows.length() == 0) throw new Fail("规则缺少 rows");
        final int n = rows.length(), goal = st.optInt("goal", 100), h = s.screen().height();
        // a button half under the title or the tab bar is left alone
        Finder.Spec go = new Finder.Spec(st.optString("btn"), true, 0.11f, 0.915f),
                claim = new Finder.Spec("领取", true, 0.11f, 0.915f), over = new Finder.Spec("re:领取$", false, 0.11f, 0.915f),
                expand = new Finder.Spec(st.optString("expand"), true, 0.11f, 0.915f), known = new Finder.Spec("我知道了", true, 0, 1),
                title = spec(st, "t"), scoreAt = new Finder.Spec(st.optString("score"), false, 0.11f, 0.915f),
                tabAt = new Finder.Spec(st.optString("tab"), true,
                        (float) region(st, "tabRegion", 0, 0), (float) region(st, "tabRegion", 1, 1));
        JSONObject other = st.optJSONObject("alt");      // row number -> steps: another way to the same page
        int[] tries = new int[n];
        long[] at = new long[n];
        boolean[] done = new boolean[n];
        List<Finder.Look> taken = new ArrayList<>();     // what the rows looked like when their 领取 was tapped
        List<Finder.Hit> takenAt = new ArrayList<>();
        long takenTime = 0;
        int score = -1, lost = 0, aligned = 0, expands = 0, ups = 0, belows = 0, idle = 0;
        boolean below = false, extra = false, reopened = false, saved = false;
        String look = "up";                              // where the score is looked for: at the start it is further down
        long veil = 0;
        // the sign-in window has no ×, and it stays open when its button had no effect (12-31)
        Finder.Spec sign = st.has("sign") ? new Finder.Spec(st.optString("sign"), true, 0.11f, 0.915f) : null;
        int signs = 0;
        long signAt = 0, coverSince = 0;
        boolean signed = false, coverTried = false;
        for (int round = 0; round < 90; round++) {
            check();
            List<Finder.Hit> all = f.all();
            all.addAll(f.ocrHits(0));
            see(all);
            Finder.Look page = f.pictureLook();
            Finder.Hit ok = first(f.filter(all, known));
            if (ok != null) {
                tapHit(ok, ok.cx(), ok.cy());
                if (signs > 0 && !signed) {
                    signed = true;
                    cur.note("签到成功");
                }
                pause(800);
                continue;
            }
            Finder.Hit open = sign == null ? null : first(f.filter(all, sign));
            if (open != null && !f.buried(open) && first(f.filter(all, title)) != null) {
                long now = System.currentTimeMillis();
                if (now - signAt < 5000) {
                    round--;
                    pause(500);
                    continue;
                }
                if (signs >= 6) {
                    evidence("sign", "签到窗口点了没反应");
                    throw new Fail("签到窗口点了 " + signs + " 次都没反应，又没有叉号，关不掉");
                }
                signs++;
                signAt = now;
                line("签到窗口还开着，再点一次「" + open.label + "」");
                tapHit(open, open.cx(), open.cy());
                pause(800);
                continue;
            }
            int cover = guard(all);
            if (cover == 1) continue;
            if (cover == 2 && (veil == 0 || System.currentTimeMillis() - veil < 30000)) {
                if (veil == 0) veil = System.currentTimeMillis();
                round--;
                pause(400);
                continue;
            }
            veil = 0;
            if (cover == 0 && f.covered() && !coverTried) {
                // a window we do not know: scrolling behind it is useless (12-31: two minutes of it)
                if (coverSince == 0) coverSince = System.currentTimeMillis();
                if (System.currentTimeMillis() - coverSince < 12000) {
                    round--;
                    pause(500);
                    continue;
                }
                coverTried = true;
                evidence("cover", "有不认识的窗口盖着页面");
                Finder.Hit reload = first(f.filter(all, tabAt));
                if (reload != null) {
                    line("有不认识的窗口盖着页面，重新点一下「" + reload.label + "」");
                    tapHit(reload, reload.cx(), reload.cy());
                    pause(2000);
                }
                continue;
            }
            if (!f.covered()) coverSince = 0;
            if (f.filter(all, title).isEmpty()) {
                if (++lost > 8) break;
                line("不在「" + title.show() + "」，回去");
                if (!backTo(st)) {
                    if (reopened || !st.has("reopen")) throw new Fail(st.optString("fail", "回不到任务列表"));
                    reopened = true;
                    exec(st.optJSONArray("reopen"));
                }
                continue;
            }
            Finder.Hit label = first(f.filter(all, scoreAt));
            int now = score(all, label);
            if (now >= 0 && now != score) {
                line("活跃度 " + now);
                score = now;
                idle = 0;
            }
            if (score >= goal) {
                cur.note("活跃度 " + score);
                return true;
            }
            Finder.Hit more = first(f.filter(all, expand));
            if (more != null && expands < 3) {
                expands++;
                tapHit(more, more.cx(), more.cy());
                pause(800);
                continue;
            }
            if (label == null && score < 0 && ups >= 8) {
                evidence("noscore", "上下都找过了，没看到活跃度");
                throw new Fail("上下都找过了，没看到「活跃度」");
            }
            // the score just under the title: then it, the chests and nine rows are on one screen
            if (label == null && !below && ups < 8) {
                ups++;
                if (!(look.equals("down") ? dragDown() : swipe(look))) look = look.equals("up") ? "down" : "up";     // the end of the page: the other way
                continue;
            }
            if (label != null) {
                ups = 0;
                look = "down";              // from now on the score can only have been scrolled off the top
                if (!below && aligned < 2 && label.cy() > h * 0.23f) {
                    aligned++;
                    int d = Math.min(label.cy() - (int) (h * 0.155f), (int) (h * 0.5f));
                    int x = s.screen().centerX(), y = s.screen().top + (int) (h * 0.8f);
                    s.drag(x, y, x, y - d, 600);
                    line("把活跃度移到顶部，任务列表尽量露全");
                    pause(700);
                    continue;
                }
            }

            List<Integer> which = new ArrayList<>();
            List<Finder.Hit[]> jobs = new ArrayList<>(), again = new ArrayList<>();
            List<Integer> whichAgain = new ArrayList<>();
            boolean all100 = true;
            for (int i = 0; i < n; i++) {
                Finder.Hit[] p = ownButton(all, new Finder.Spec(rows.optString(i), false, 0, 1), go, over);
                if (p != null) done[i] = !p[1].label.equals(st.optString("btn"));
                all100 &= done[i];
                if (p == null || done[i] || tries[i] >= 4) continue;
                List<Finder.Hit[]> to = tries[i] == 0 ? jobs : again;
                List<Integer> toWhich = tries[i] == 0 ? which : whichAgain;
                int k = 0;                  // from the top down: a visited row moves up, the ones below it stay
                while (k < to.size() && to.get(k)[1].cy() < p[1].cy()) k++;
                to.add(k, p);
                toWhich.add(k, i);
            }
            Finder.Hit tab = first(f.filter(all, tabAt));

            if (!jobs.isEmpty()) {
                idle = 0;
                for (int k = 0; k < jobs.size(); k++) {
                    Finder.Hit[] p = jobs.get(k);
                    if (!unmoved(page, p[1])) break;
                    int i = which.get(k);
                    tries[i]++;
                    at[i] = System.currentTimeMillis();
                    line("「" + p[0].label + "」点开就返回");
                    int left = visitOne(p[1], tab, st);
                    if (left < 0 && !saved) {
                        saved = true;
                        evidence("nojump", "点了「" + p[0].label + "」没有跳转");
                    }
                    if (left <= 0) break;
                }
                continue;
            }

            List<Finder.Hit> gifts = new ArrayList<>();
            for (Finder.Hit g : f.filter(all, claim)) {     // only the 领取 of a daily task, not of other offers below
                for (Finder.Hit r : all) {
                    if (r.label.contains("今日") && Math.abs(r.cy() - g.cy()) < g.h() * 0.7f) {
                        gifts.add(g);
                        break;
                    }
                }
            }
            boolean waiting = false;
            if (System.currentTimeMillis() - takenTime < 3500) {
                // still the old list: the rows already taken have not been moved away yet
                for (int k = gifts.size() - 1; k >= 0; k--) {
                    for (int t = 0; t < taken.size(); t++) {
                        if (Math.abs(takenAt.get(t).cy() - gifts.get(k).cy()) < 12 && page != null
                                && taken.get(t) != null && page.row(taken.get(t), gifts.get(k))) {
                            gifts.remove(k);
                            waiting = true;
                            break;
                        }
                    }
                }
            }
            if (waiting) {                  // the list is about to change: no tap until it has
                pause(300);
                continue;
            }
            if (!gifts.isEmpty()) {
                idle = 0;
                taken.clear();
                takenAt.clear();
                // One at a time: of three quick taps the server took only the first (12-30 and 12-31, every time), and
                // the others only delayed the next look.
                Finder.Hit g = gifts.get(0);
                for (Finder.Hit x : gifts) if (x.cy() > g.cy()) g = x;
                if (!unmoved(page, g)) continue;
                tapHit(g, g.cx(), g.cy());
                taken.add(page);
                takenAt.add(g);
                takenTime = System.currentTimeMillis();
                pause(500);
                continue;
            }

            if (!again.isEmpty()) {
                int i = whichAgain.get(0);
                Finder.Hit[] p = again.get(0);
                if (System.currentTimeMillis() - at[i] < 4000) {       // give the list time to show the visit
                    pause(500);
                    continue;
                }
                if (!unmoved(page, p[1])) continue;
                tries[i]++;
                idle = 0;
                JSONArray way = other == null ? null : other.optJSONArray(String.valueOf(i));
                line("「" + p[0].label + "」还没算上，第 " + tries[i] + " 次");
                if (tries[i] == 3 && way != null) {
                    exec(way);
                } else {
                    try {
                        JSONObject slow = new JSONObject(st.toString());
                        slow.put("leave", 6000).put("dwell", 1000 * tries[i]);
                        visitOne(p[1], tab, slow);
                    } catch (org.json.JSONException e) {
                        throw new Fail("规则有误：" + e.getMessage());
                    }
                }
                at[i] = System.currentTimeMillis();
                continue;
            }

            if (below) {
                below = false;              // seen what is further down: back up to the score
                ups = 0;
                aligned = 0;
                swipe("down");
                continue;
            }
            if (idle++ < 2) {               // the score follows the last 领取 a moment later
                pause(900);
                continue;
            }
            if (score < 0 && all100) {
                line("读不到活跃度的数字，任务都已完成");
                return true;
            }
            if (!all100 && belows < 2) {
                belows++;
                below = swipe("up");
                idle = 0;
                continue;
            }
            if (!extra && st.has("extra")) {
                extra = true;
                idle = 0;
                belows = 0;
                exec(st.optJSONArray("extra"));
                continue;
            }
            break;
        }
        cur.note(score < 0 ? "没读到活跃度" : "活跃度只到 " + score);
        return false;
    }

    private static Finder.Hit first(List<Finder.Hit> hits) { return hits.isEmpty() ? null : hits.get(0); }

    /** The number written under (or right behind) the label, or -1. */
    private static int score(List<Finder.Hit> all, Finder.Hit label) {
        if (label == null) return -1;
        String own = label.label.replaceAll("\\D", "");
        if (!own.isEmpty()) return Integer.parseInt(own);
        for (Finder.Hit x : all) {
            int dy = x.cy() - label.cy();
            if (x.label.matches("\\d{1,3}") && Math.abs(x.cx() - label.cx()) < label.r.width() * 0.6f
                    && dy > label.h() * 0.4f && dy < label.h() * 2.2f) return Integer.parseInt(x.label);
        }
        return -1;
    }

    /**
     * Just before a tap: is the row still where it was read? A list that refreshes in between moves a red
     * 去完成 under the finger (12-26, 00:07:52).
     */
    private boolean unmoved(Finder.Look read, Finder.Hit button) {
        Finder.Look now = f.look();
        if (now == null || read == null || now.row(read, button)) return true;
        line("列表刚刷新，重新看一遍再点");
        return false;
    }

    /**
     * A row with the button on its own line, whichever of the two it is: {row, button} or null. Stricter than
     * pair(), which would take the 去完成 of the next row when this one already shows 领取.
     */
    private Finder.Hit[] ownButton(List<Finder.Hit> all, Finder.Spec row, Finder.Spec go, Finder.Spec over) {
        List<Finder.Hit> buttons = new ArrayList<>(f.filter(all, go));
        buttons.addAll(f.filter(all, over));
        for (Finder.Hit r : f.filter(all, row)) {
            Finder.Hit best = null;
            for (Finder.Hit b : buttons) {
                int dy = Math.abs(b.cy() - r.cy());
                if (dy <= Math.max(Math.min(r.h(), b.h()) * 0.7, 12) && b.cx() > r.cx()
                        && (best == null || dy < Math.abs(best.cy() - r.cy()))) best = b;
            }
            if (best != null) return new Finder.Hit[]{r, best};
        }
        return null;
    }

    /** Opens one page and comes back: 1 the list is showing again, 0 not certain, -1 no page had opened in time. */
    private int visitOne(Finder.Hit button, Finder.Hit tab, JSONObject st) {
        Finder.Look before = f.look();
        tapHit(button, button.cx(), button.cy());
        if (before == null) {               // no screenshots: go by the text instead
            pause(1500);
            return 0;
        }
        long end = System.currentTimeMillis() + st.optLong("leave", 2500);
        Finder.Look now = null;
        boolean away = false;
        while (!away && System.currentTimeMillis() < end) {
            check();
            pause(60);
            now = f.look();
            away = now != null && now.body(before) < 0.45;
        }
        if (!away) {
            line("页面没有跳转");
            return -1;
        }
        pause(st.optLong("dwell", 0));
        if (tab == null) return 0;      // Back on a tab page would close the mini program: read the page first
        boolean onTab = now.tabs(before, tab.cy()) >= 0.5;
        if (onTab) {                        // a page sliding in covers the tab bar a moment later
            pause(150);
            now = f.look();
            onTab = now != null && now.tabs(before, tab.cy()) >= 0.5;
        }
        if (!onTab) {
            // an ad came up at this very moment (忍者站 leads to 首页, where ads wait): Back would close the whole
            // mini program, so let the next round read the page and close the ad
            pause(120);
            now = f.look();
            if (now != null && now.veiled(tab.cy())) {
                line("页面被盖住了，先不按返回");
                return 0;
            }
        }
        leavePage(onTab, tab);
        boolean retried = false;
        end = System.currentTimeMillis() + 3500;
        while (System.currentTimeMillis() < end) {
            check();
            pause(60);
            now = f.look();
            if (now == null) return 0;
            if (now.body(before) >= 0.6) return 1;
            // still on a tab page after 1.2 s: Back led to another tab, or the tap on the tab was lost
            if (!retried && now.tabs(before, tab.cy()) >= 0.5 && end - System.currentTimeMillis() < 2300) {
                retried = true;
                tapAt(tab.cx(), tab.cy(), tab.label);
            }
        }
        return 0;
    }

    private void leavePage(boolean onTab, Finder.Hit tab) {
        if (onTab) {
            tapAt(tab.cx(), tab.cy(), tab.label);
        } else {
            s.pressBack();
            line("返回");
        }
    }

    private boolean tapRow(JSONObject st) {
        uncovers = 0;
        return tapRowOpen(st);
    }

    private boolean tapRowOpen(JSONObject st) {
        Finder.Spec row = spec(st, "row");
        Finder.Spec btn = new Finder.Spec(st.optString("btn"), st.optBoolean("btnExact", true), 0, 1);
        // the row can be readable while its button is not (心悦俱乐部: 去领取 is only on the picture),
        // so the pair is looked for in both kinds of text together
        Finder.Hit[] pair = seek(all -> pair(all, row, btn), st.optLong("timeout", 3000), true, st);
        if (pair == null) return false;
        Finder.Hit b = settle(all -> {
            Finder.Hit[] now = pair(all, row, btn);
            return now == null ? null : now[1];
        }, pair[1]);
        if (uncover(b, st)) return tapRowOpen(st);
        line("「" + pair[0].label + "」那一行：");
        tapHit(b, b.cx(), b.cy());
        choice = null;
        pause(st.optLong("after", 1800));
        return true;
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
        uncovers = 0;
        return tapNearOpen(st);
    }

    private boolean tapNearOpen(JSONObject st) {
        Finder.Spec anchor = spec(st, "anchor");
        Finder.Spec ref = st.has("sameRowAs")
                ? new Finder.Spec(st.optString("sameRowAs"), st.optBoolean("refExact", true), 0, 1) : null;
        double tol = st.optDouble("rowTol", 4);
        List<Finder.Hit> anchors = seek(all -> {
            List<Finder.Hit> found = anchors(all, anchor, ref, tol);
            return found.isEmpty() ? null : found;
        }, st.optLong("timeout", 3000), true, st);
        if (anchors == null) return false;
        Finder.Hit a = anchors.get(0);
        if ("rightmost".equals(st.optString("pick"))) {
            for (Finder.Hit x : anchors) if (x.cx() > a.cx()) a = x;
        }
        if (uncover(a, st)) return tapNearOpen(st);
        // dx/dy count in text heights, fx/fy in screen heights (steadier: OCR boxes vary in height)
        Rect sc = s.screen();
        int x = clamp(a.cx() + (int) Math.round(st.optDouble("dx", 0) * a.h() + st.optDouble("fx", 0) * sc.height()),
                sc.left + 2, sc.right - 2);
        int y = clamp(a.cy() + (int) Math.round(st.optDouble("dy", 0) * a.h() + st.optDouble("fy", 0) * sc.height()),
                sc.top + 2, sc.bottom - 2);
        tapAt(x, y, "「" + a.label + "」旁边");
        pause(st.optLong("after", 1500));
        return true;
    }

    private boolean tapAll(JSONObject st) {
        Finder.Spec sp = spec(st, "t");
        int max = st.optInt("max", 10);
        int scroll = st.optInt("scroll", 0);
        Set<String> tapped = new HashSet<>();   // row text + place: the same one is never tapped twice
        int count = 0;
        while (count < max) {
            check();
            Finder.Hit h = fresh(sp, tapped);
            if (h == null && count > 0) {
                pause(1200);                    // the list may not have been refreshed yet
                h = fresh(sp, tapped);
            }
            for (int k = 0; h == null && k < scroll; k++) {
                if (!swipe(st.optString("dir", "up"))) break;
                h = fresh(sp, tapped);
            }
            if (h == null) break;
            final Finder.Hit found = h;
            h = settle(all -> nearest(f.filter(all, sp), found), h);   // the list may still be gliding
            String row = rowText(h);
            tapped.add(row + "@" + key(h));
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

    private Finder.Hit fresh(Finder.Spec sp, Set<String> tapped) {
        for (Finder.Hit h : f.findAny(sp)) if (!tapped.contains(rowText(h) + "@" + key(h))) return h;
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
        if (waitFirst(sp, st.optLong("timeout", 1500), true, st) != null) return true;
        for (int i = 0; i < max; i++) {
            boolean moved = swipe(st.optString("dir", "up"));
            if (waitFirst(sp, 0) != null) return true;
            if (!moved) return false;     // end of the page
        }
        return false;
    }

    private boolean backTo(JSONObject st) {
        Finder.Spec target = spec(st, "t");
        Finder.Spec tab = st.has("tab") ? new Finder.Spec(st.optString("tab"), true,
                (float) region(st, "tabRegion", 0, 0), (float) region(st, "tabRegion", 1, 1)) : null;
        int max = st.optInt("max", 3);
        for (int i = 0; i < max; i++) {
            if (waitFirst(target, 2500) != null) return true;
            if (tab != null && tapIfPresent(tab, 500)) {
                pause(700);
                continue;
            }
            s.pressBack();
            line("返回");
            pause(700);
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
        Finder.Hit h = waitFirst(sp, timeout, ocr, null);
        if (h == null) return false;
        tapAt(h.cx(), h.cy(), h.label);
        return true;
    }

    private Finder.Hit waitFirst(Finder.Spec sp, long timeout) { return waitFirst(sp, timeout, true, null); }

    private Finder.Hit waitFirst(Finder.Spec sp, long timeout, boolean ocr, JSONObject st) {
        return seek(all -> {
            List<Finder.Hit> hits = f.filter(all, sp);
            return hits.isEmpty() ? null : hits.get(0);
        }, timeout, ocr, st);
    }

    /**
     * Looks for something until the timeout, but does not sit it out: once the page has finished
     * changing and it is not there, the answer is "not there" at once. The page counts as finished when
     * two looks in a row read the same words, nothing says 加载中, and the last tap has had its effect (the
     * words changed, or 3.5 s passed – rule field "still"). Rule field "patient": wait the full timeout.
     */
    private <T> T seek(Function<List<Finder.Hit>, T> test, long timeout, boolean ocr, JSONObject st) {
        boolean patient = st != null && st.optBoolean("patient");
        long still = st == null ? 3500 : st.optLong("still", 3500);
        long start = System.currentTimeMillis(), end = start + timeout;
        Set<String> prev = null;
        long prevAt = 0;
        boolean bannerTried = false, stripTried = false;
        // timeout 0 only asks about the page as it was just read
        boolean guarded = ocr && timeout > 0 && (st == null || st.optBoolean("guard", true));
        while (true) {
            check();
            List<Finder.Hit> all = f.all();
            if (askUser(st, all)) {
                prev = null;
                start = System.currentTimeMillis();
                end = start + timeout;
                continue;
            }
            T hit = test.apply(all);
            if (hit != null) return hit;
            boolean last = System.currentTimeMillis() >= end;
            if (ocr) {
                // the first look may reuse the picture of the step before (nothing was tapped since)
                all.addAll(f.ocrHits(prev == null ? 1500 : 500));
                Set<String> words = see(all);
                if (askUser(st, all)) {     // before the test: the page behind the window can still be read
                    prev = null;
                    start = System.currentTimeMillis();
                    end = start + timeout;
                    continue;
                }
                hit = test.apply(all);
                if (hit != null) return hit;
                int over = guarded ? guard(all) : 0;
                if (over != 0) {
                    prev = null;
                    end = Math.max(end, System.currentTimeMillis() + (over == 1 ? 6000 : 3000));
                    pause(over == 1 ? 200 : 400);
                    continue;
                }
                long now = System.currentTimeMillis();
                if (!patient && !last) {
                    if (settledActions == s.actions && now - settledAt < 3000) last = true;   // already known to be finished
                    else if (prev != null && now - prevAt >= 600 && finished(prev, words, now, still)) {
                        settledActions = s.actions;
                        settledAt = now;
                        last = true;
                    }
                }
                if (prev == null || now - prevAt >= 600) {
                    prev = words;
                    prevAt = now;
                }
            }
            if (last && ocr && !bannerTried && s.banner() != null) {
                bannerTried = true;       // a message banner may be covering it: move it away, look again
                hideBanner();
                prev = null;
                end = Math.max(end, System.currentTimeMillis() + 1500);
                continue;
            }
            if (last && ocr && !stripTried && timeout >= 4000 && underStrip(all)) {
                stripTried = true;        // it may be under our own strip: take that away and read once more
                s.overlay.visible(false);
                try {
                    pause(250);
                    f.forgetPicture();
                    all = f.ocrHits(0);
                    hit = test.apply(all);
                } finally {
                    s.overlay.visible(true);
                }
                if (hit != null) {
                    line("要找的内容被悬浮条挡住了，挪开后找到");
                    return hit;
                }
            }
            if (last) return null;
            pause(250);
        }
    }

    /** Whether the page reaches under the strip with 停止 (a page as wide as the screen, like QQ浏览器). */
    private boolean underStrip(List<Finder.Hit> all) {
        Rect strip = s.overlay.rect();
        if (strip == null) return false;
        for (Finder.Hit h : all) {
            if ("ocr".equals(h.pkg) && h.r.right > strip.left && h.cy() > s.screen().height() * 0.1f) return true;
        }
        return false;
    }

    /** Remembers the words on screen, and which ones were there before the last tap/swipe/back. */
    private Set<String> see(List<Finder.Hit> all) {
        Set<String> words = new HashSet<>();
        for (Finder.Hit h : all) words.add(h.label);
        if (s.actions != seenActions) {
            seenBefore = seenNow;
            seenActions = s.actions;
        }
        seenNow = words;
        return words;
    }

    private boolean finished(Set<String> prev, Set<String> words, long now, long still) {
        if (words.size() < 5) return false;                    // blank or splash page
        for (String w : words) {
            if (w.contains("正在抽取") || (w.contains("跳过") && w.length() <= 5)) return false;   // 跳过4: an opening ad
            // short labels only: 「礼包领取中」 is a progress text, 「…特权福利限时领取中」 is an ad line
            for (String b : BUSY) if (w.contains(b) && w.length() <= b.length() + 5) return false;
        }
        long since = now - s.actionAt;
        if (since < 1200 || alike(prev, words) < 0.8) return false;
        return s.actionWasSwipe || since >= still || alike(seenBefore, words) < 0.7;
    }

    /** Share of words two looks have in common, 0..1. */
    private static double alike(Set<String> a, Set<String> b) {
        if (a.isEmpty() && b.isEmpty()) return 1;
        int both = 0;
        for (String x : a) if (b.contains(x)) both++;
        return both / (double) (a.size() + b.size() - both);
    }

    /** Swipes a message banner up out of the way (the message stays in the notification shade). */
    private void hideBanner() {
        Rect b = s.banner();
        if (b == null) return;
        line("有消息横幅挡着，往上划走");
        s.swipeKeepingPage(b.centerX(), b.centerY(), b.centerX(), s.screen().top + 1, 120);
        long end = System.currentTimeMillis() + 6000;
        while (System.currentTimeMillis() < end && s.banner() != null) pause(250);
        pause(700);          // still fading out it takes the tap (Android 11 emulator 12-25)
        f.forgetPicture();
    }

    /** A message banner (微信, QQ …) over the target would take the tap. */
    private void waitForBanner(int x, int y) {
        for (int i = 0; i < 2; i++) {
            Rect b = s.banner();
            if (b == null || !b.contains(x, y)) return;
            hideBanner();
        }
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

    /** Swipes; false when the page did not move (its end, or it cannot scroll). */
    private boolean swipe(String dir) {
        String before = signature();
        doSwipe(dir);
        boolean moved = before.isEmpty() || !before.equals(signature());
        line("滑动 " + dir + (moved ? "" : "（页面没动，到头了）"));
        return moved;
    }

    /** Back towards the top by a third of the screen, without rolling on; false when the page did not move. */
    private boolean dragDown() {
        String before = signature();
        Rect sc = s.screen();
        s.drag(sc.centerX(), sc.top + (int) (sc.height() * 0.4), sc.centerX(), sc.top + (int) (sc.height() * 0.73), 500);
        pause(300);
        boolean moved = before.isEmpty() || !before.equals(signature());
        line("往回拖一点" + (moved ? "" : "（页面没动，到头了）"));
        return moved;
    }

    /** The words on screen and roughly where they are. */
    private String signature() {
        List<Finder.Hit> all = f.all();
        if (all.size() < 12) all.addAll(f.ocrHits(1500));   // the app exposes (almost) no text
        StringBuilder b = new StringBuilder();
        for (Finder.Hit h : all) b.append(h.label).append(h.cy() / 24).append(',').append(h.cx() / 24).append(';');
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
        pause(700);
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
