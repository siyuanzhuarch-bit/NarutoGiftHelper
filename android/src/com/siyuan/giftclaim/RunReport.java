package com.siyuan.giftclaim;

import android.content.Context;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** What one run did, platform by platform; the last 30 runs are kept in files/history.json. */
final class RunReport {
    static final String OK = "OK", WARN = "WARN", FAIL = "FAIL", STOPPED = "STOPPED";

    static final class Platform {
        String id, name, status = OK, error = "";
        long ms;
        final List<String> notes = new ArrayList<>();
        final List<String> log = new ArrayList<>();
        final List<String> files = new ArrayList<>();

        void note(String s) { notes.add(s); }

        void warn(String s) {
            notes.add(s);
            if (OK.equals(status)) status = WARN;
        }

        String icon() {
            switch (status) {
                case OK: return "✅";
                case WARN: return "⚠️";
                case STOPPED: return "⏹";
                default: return "❌";
            }
        }

        JSONObject json() throws Exception {
            JSONObject j = new JSONObject();
            j.put("id", id).put("name", name).put("status", status).put("error", error).put("ms", ms);
            j.put("notes", new JSONArray(notes)).put("log", new JSONArray(log)).put("files", new JSONArray(files));
            return j;
        }

        static Platform from(JSONObject j) {
            Platform p = new Platform();
            p.id = j.optString("id");
            p.name = j.optString("name");
            p.status = j.optString("status", OK);
            p.error = j.optString("error");
            p.ms = j.optLong("ms");
            list(j.optJSONArray("notes"), p.notes);
            list(j.optJSONArray("log"), p.log);
            list(j.optJSONArray("files"), p.files);
            return p;
        }
    }

    long id;
    long start, end;
    String trigger = "", app = "", rules = "", device = "", stop = "";
    final List<Platform> platforms = new ArrayList<>();

    static RunReport begin(Context c, String trigger, Rules r) {
        RunReport rep = new RunReport();
        rep.id = System.currentTimeMillis();
        rep.start = rep.id;
        rep.trigger = trigger;
        rep.app = Rules.appVersion(c) + " (" + Rules.appCode(c) + ")";
        rep.rules = "v" + r.version() + " " + r.source + (r.updated().isEmpty() ? "" : " " + r.updated());
        rep.device = Build.MANUFACTURER + " " + Build.MODEL + " · Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")";
        return rep;
    }

    String when() { return new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(new Date(start)); }

    String overall() {
        boolean fail = false, warn = false, stopped = false;
        for (Platform p : platforms) {
            if (FAIL.equals(p.status)) fail = true;
            else if (WARN.equals(p.status)) warn = true;
            else if (STOPPED.equals(p.status)) stopped = true;
        }
        return fail ? FAIL : stopped ? STOPPED : warn ? WARN : OK;
    }

    /** Short summary for the result dialog and the home page. */
    String summary() {
        StringBuilder b = new StringBuilder();
        for (Platform p : platforms) {
            b.append(p.icon()).append(' ').append(p.name);
            if (!p.notes.isEmpty()) b.append("：").append(String.join("；", p.notes));
            if (!p.error.isEmpty()) b.append(p.notes.isEmpty() ? "：" : "；").append(p.error);
            b.append('\n');
        }
        if (!stop.isEmpty()) b.append("⏹ 已停止：").append(stop).append('\n');
        b.append("用时 ").append(Math.max(1, (end - start) / 1000)).append(" 秒");
        return b.toString();
    }

    /** The full report to paste to Claude / GPT: versions, every step, and what was on screen when something went wrong. */
    String full(Context c) {
        StringBuilder b = new StringBuilder();
        b.append("# 火影礼包助手 运行报告 ").append(when()).append('\n');
        b.append("App ").append(app).append(" · 规则 ").append(rules).append('\n');
        b.append(device).append(" · 触发方式：").append(trigger).append('\n');
        b.append('\n').append(summary()).append("\n");
        for (Platform p : platforms) {
            b.append("\n## ").append(p.icon()).append(' ').append(p.name).append("（").append(p.ms / 1000).append(" 秒）\n");
            for (String l : p.log) b.append("  ").append(l).append('\n');
            for (String f : p.files) {
                if (!f.endsWith(".txt")) continue;
                File file = new File(Diag.runDir(c, id), f);
                if (!file.exists()) continue;
                b.append("\n### 出问题时的屏幕文字 ").append(f).append('\n');
                String t = readText(file);
                b.append(t.length() > 3500 ? t.substring(0, 3500) + "\n……（完整内容在诊断包里）" : t);
            }
        }
        return b.toString();
    }

    JSONObject json() throws Exception {
        JSONObject j = new JSONObject();
        j.put("id", id).put("start", start).put("end", end).put("trigger", trigger)
                .put("app", app).put("rules", rules).put("device", device).put("stop", stop);
        JSONArray a = new JSONArray();
        for (Platform p : platforms) a.put(p.json());
        j.put("platforms", a);
        return j;
    }

    static RunReport from(JSONObject j) {
        RunReport r = new RunReport();
        r.id = j.optLong("id");
        r.start = j.optLong("start");
        r.end = j.optLong("end");
        r.trigger = j.optString("trigger");
        r.app = j.optString("app");
        r.rules = j.optString("rules");
        r.device = j.optString("device");
        r.stop = j.optString("stop");
        JSONArray a = j.optJSONArray("platforms");
        if (a != null) for (int i = 0; i < a.length(); i++) r.platforms.add(Platform.from(a.optJSONObject(i)));
        return r;
    }

    // ------------------------------------------------------------------ history

    static synchronized void save(Context c, RunReport r) {
        try {
            List<RunReport> all = history(c);
            all.add(0, r);
            while (all.size() > 30) all.remove(all.size() - 1);
            JSONArray a = new JSONArray();
            for (RunReport x : all) a.put(x.json());
            try (FileOutputStream out = new FileOutputStream(new File(c.getFilesDir(), "history.json"))) {
                out.write(a.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception e) {
            Log.app(c, "保存运行记录失败：" + e);
        }
    }

    static synchronized List<RunReport> history(Context c) {
        List<RunReport> out = new ArrayList<>();
        File f = new File(c.getFilesDir(), "history.json");
        if (!f.exists()) return out;
        try (InputStream in = new FileInputStream(f)) {
            JSONArray a = new JSONArray(Rules.read(in));
            for (int i = 0; i < a.length(); i++) out.add(from(a.getJSONObject(i)));
        } catch (Exception e) {
            Log.app(c, "读取运行记录失败：" + e);
        }
        return out;
    }

    static RunReport last(Context c) {
        List<RunReport> h = history(c);
        return h.isEmpty() ? null : h.get(0);
    }

    private static void list(JSONArray a, List<String> into) {
        if (a == null) return;
        for (int i = 0; i < a.length(); i++) into.add(a.optString(i));
    }

    static String readText(File f) {
        try (InputStream in = new FileInputStream(f)) {
            return Rules.read(in);
        } catch (Exception e) {
            return "";
        }
    }
}
