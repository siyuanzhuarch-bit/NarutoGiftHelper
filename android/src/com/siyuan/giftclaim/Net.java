package com.siyuan.giftclaim;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * Talks to GitHub: new app version (public releases), newer rules (public raw file) and,
 * only if the user saved a token, uploading run reports to their private diagnostics repo.
 * No secret is in the code.
 */
final class Net {
    static final String REPO = "siyuanzhuarch-bit/NarutoGiftHelper";
    static final String LATEST_APK = "https://github.com/" + REPO + "/releases/latest/download/NarutoGiftHelper.apk";
    static final String RELEASES_PAGE = "https://github.com/" + REPO + "/releases/latest";

    private Net() {}

    static final class Reply {
        final int status;
        final String body;

        Reply(int status, String body) {
            this.status = status;
            this.body = body;
        }
    }

    static Reply http(String method, String url, String token, String json) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(12000);
        c.setReadTimeout(20000);
        c.setRequestMethod(method);
        c.setRequestProperty("User-Agent", "NarutoGiftHelper");
        c.setRequestProperty("Accept", "application/vnd.github+json");
        if (token != null && !token.isEmpty()) c.setRequestProperty("Authorization", "Bearer " + token);
        if (json != null) {
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            try (OutputStream out = c.getOutputStream()) {
                out.write(json.getBytes(StandardCharsets.UTF_8));
            }
        }
        int status = c.getResponseCode();
        InputStream in = status >= 400 ? c.getErrorStream() : c.getInputStream();
        String body = in == null ? "" : Rules.read(in);
        c.disconnect();
        return new Reply(status, body);
    }

    // ------------------------------------------------------------------ app update

    /** Checks the latest release. Returns a message; saves the download link if newer. */
    static String checkUpdate(Context c) {
        try {
            Reply r = http("GET", "https://api.github.com/repos/" + REPO + "/releases/latest", null, null);
            if (r.status == 404) return "还没有发布版本";
            if (r.status != 200) return "检查更新失败（" + r.status + "）";
            JSONObject j = new JSONObject(r.body);
            String tag = j.optString("tag_name").replaceFirst("^v", "");
            String url = LATEST_APK;
            JSONArray assets = j.optJSONArray("assets");
            if (assets != null) {
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject a = assets.getJSONObject(i);
                    if (a.optString("name").endsWith(".apk")) url = a.optString("browser_download_url", url);
                    if ("NarutoGiftHelper.apk".equals(a.optString("name"))) break;
                }
            }
            SharedPreferences.Editor e = Prefs.of(c).edit();
            if (newer(tag, Rules.appVersion(c))) {
                e.putString(Prefs.UPDATE_TAG, tag).putString(Prefs.UPDATE_URL, url)
                        .putString(Prefs.UPDATE_PAGE, j.optString("html_url", RELEASES_PAGE)).apply();
                return "有新版本 " + tag + "（你现在是 " + Rules.appVersion(c) + "）";
            }
            e.remove(Prefs.UPDATE_TAG).apply();
            return "App 已是最新（" + Rules.appVersion(c) + "）";
        } catch (Exception ex) {
            return "检查更新失败：" + ex.getMessage();
        }
    }

    static boolean newer(String a, String b) {
        String[] x = a.split("[^0-9]+"), y = b.split("[^0-9]+");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length && !x[i].isEmpty() ? Integer.parseInt(x[i]) : 0;
            int q = i < y.length && !y[i].isEmpty() ? Integer.parseInt(y[i]) : 0;
            if (p != q) return p > q;
        }
        return false;
    }

    // ------------------------------------------------------------------ rules

    static String updateRules(Context c) {
        try {
            Reply r = http("GET", Rules.RAW_URL + "?t=" + System.currentTimeMillis(), null, null);
            if (r.status != 200) return "获取在线规则失败（" + r.status + "）";
            return Rules.offer(c, r.body);
        } catch (Exception e) {
            return "获取在线规则失败：" + e.getMessage();
        }
    }

    /** Once a day, quietly: rules and app version. */
    static void dailyCheck(Context c, Runnable done) {
        SharedPreferences p = Prefs.of(c);
        if (Prefs.today().equals(p.getString(Prefs.LAST_CHECK, ""))) return;
        new Thread(() -> {
            String a = updateRules(c);
            String b = checkUpdate(c);
            Log.app(c, "每日检查：" + a + "；" + b);
            p.edit().putString(Prefs.LAST_CHECK, Prefs.today()).apply();
            if (done != null) done.run();
        }, "daily-check").start();
    }

    // ------------------------------------------------------------------ diagnostics upload

    static boolean uploadConfigured(Context c) {
        SharedPreferences p = Prefs.of(c);
        return p.getBoolean(Prefs.AUTO_UPLOAD, true) && !p.getString(Prefs.TOKEN, "").isEmpty();
    }

    /**
     * After every run (or only runs with a problem, if the user chose that): report + evidence to the
     * private repo. A failed upload stays pending and is retried the next time the app opens.
     */
    static void uploadAsync(Context c, RunReport r) {
        if (!uploadConfigured(c)) return;
        if (Prefs.of(c).getBoolean(Prefs.UPLOAD_PROBLEMS_ONLY, false) && RunReport.OK.equals(r.overall())) return;
        addPending(c, r.id);
        new Thread(() -> uploadPending(c), "diag-upload").start();
    }

    /** Uploads every pending run (oldest first); called after a run and when the app opens. */
    static synchronized void uploadPending(Context c) {
        if (!uploadConfigured(c)) return;
        java.util.Set<String> pending = new java.util.TreeSet<>(Prefs.of(c).getStringSet(Prefs.UPLOAD_PENDING, new java.util.HashSet<>()));
        if (pending.isEmpty()) return;
        for (RunReport r : RunReport.history(c)) {
            if (!pending.contains(String.valueOf(r.id))) continue;
            String msg = upload(c, r);
            boolean ok = msg.startsWith("已上传");
            Log.app(c, "上传诊断：" + msg);
            Prefs.of(c).edit().putString(Prefs.UPLOAD_LAST, (ok ? "✅ " : "❌ ") + Log.now() + " " + msg).apply();
            if (!ok) return;          // keep it pending; try again next time
            removePending(c, r.id);
        }
        // runs no longer in history cannot be uploaded any more
        Prefs.of(c).edit().putStringSet(Prefs.UPLOAD_PENDING, new java.util.HashSet<>()).apply();
    }

    private static synchronized void addPending(Context c, long id) {
        java.util.Set<String> s = new java.util.HashSet<>(Prefs.of(c).getStringSet(Prefs.UPLOAD_PENDING, new java.util.HashSet<>()));
        s.add(String.valueOf(id));
        Prefs.of(c).edit().putStringSet(Prefs.UPLOAD_PENDING, s).apply();
    }

    private static synchronized void removePending(Context c, long id) {
        java.util.Set<String> s = new java.util.HashSet<>(Prefs.of(c).getStringSet(Prefs.UPLOAD_PENDING, new java.util.HashSet<>()));
        s.remove(String.valueOf(id));
        Prefs.of(c).edit().putStringSet(Prefs.UPLOAD_PENDING, s).apply();
    }

    static int pendingCount(Context c) {
        return Prefs.of(c).getStringSet(Prefs.UPLOAD_PENDING, new java.util.HashSet<>()).size();
    }

    static String upload(Context c, RunReport r) {
        SharedPreferences p = Prefs.of(c);
        String token = p.getString(Prefs.TOKEN, "");
        String repo = repo(c);
        if (token.isEmpty()) return "没有填写 token";
        String day = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.CHINA).format(new java.util.Date(r.start));
        String dir = "runs/" + day + "/" + r.id + "-" + r.overall() + "/";
        try {
            int n = 0;
            put(token, repo, dir + "report.md", r.full(c).getBytes(StandardCharsets.UTF_8), "运行报告 " + r.when() + " " + r.overall());
            n++;
            put(token, repo, dir + "report.json", r.json().toString(2).getBytes(StandardCharsets.UTF_8), "运行报告 " + r.when());
            n++;
            File[] files = Diag.runDir(c, r.id).listFiles();
            if (files != null) {
                for (File f : files) {
                    put(token, repo, dir + "evidence/" + f.getName(), readAll(f), "证据 " + r.when() + " " + f.getName());
                    n++;
                }
            }
            return "已上传 " + n + " 个文件到 " + repo + "/" + dir;
        } catch (Exception e) {
            return "上传失败：" + e.getMessage();
        }
    }

    static String repo(Context c) {
        String r = Prefs.of(c).getString(Prefs.DIAG_REPO, Prefs.DEFAULT_DIAG_REPO).trim();
        return r.replaceFirst("^https?://github\\.com/", "").replaceFirst("\\.git$", "").replaceAll("/+$", "");
    }

    /** Checks the token can READ and WRITE the repo by writing a small file (the usual mistake is read-only). */
    static String testToken(Context c) {
        SharedPreferences p = Prefs.of(c);
        String repo = repo(c);
        String token = p.getString(Prefs.TOKEN, "");
        if (token.isEmpty()) return "还没有填写 token";
        try {
            Reply r = http("GET", "https://api.github.com/repos/" + repo, token, null);
            if (r.status == 401) return "❌ token 无效或已过期，请重新生成";
            if (r.status == 404) return "❌ 找不到仓库 " + repo + "。检查仓库名，或在 token 的 Repository access 里选上这个仓库";
            if (r.status != 200) return "❌ 读取仓库失败（" + r.status + "）";
            if (!new JSONObject(r.body).optBoolean("private", false)) {
                return "⚠️ " + repo + " 是公开仓库。截图里有你的账号信息，请改成私有仓库再用";
            }
            put(token, repo, "test/连接测试-" + System.currentTimeMillis() + ".txt",
                    ("火影礼包助手连接测试 " + Log.now()).getBytes(StandardCharsets.UTF_8), "连接测试");
            p.edit().putString(Prefs.UPLOAD_LAST, "✅ " + Log.now() + " 测试写入成功").apply();
            return "✅ 一切正常：能读也能写入 " + repo + "\n以后每次运行完都会自动上传报告。";
        } catch (Exception e) {
            String m = String.valueOf(e.getMessage());
            if (m.startsWith("403")) return "❌ token 只能读不能写。到 token 设置里把 Contents 改成 Read and write";
            return "❌ 写入失败：" + m;
        }
    }

    private static void put(String token, String repo, String path, byte[] data, String msg) throws Exception {
        put(token, repo, path, data, msg, null);
    }

    /** branch null = the repo's default branch (the app always uses that; tests use a throwaway branch). */
    static void put(String token, String repo, String path, byte[] data, String msg, String branch) throws Exception {
        StringBuilder enc = new StringBuilder();
        for (String part : path.split("/")) {
            if (enc.length() > 0) enc.append('/');
            enc.append(URLEncoder.encode(part, "UTF-8").replace("+", "%20"));
        }
        JSONObject body = new JSONObject();
        body.put("message", msg);
        body.put("content", Base64.encodeToString(data, Base64.NO_WRAP));
        if (branch != null) body.put("branch", branch);
        Reply r = http("PUT", "https://api.github.com/repos/" + repo + "/contents/" + enc, token, body.toString());
        if (r.status == 422 && r.body.contains("sha")) return;   // already there from an earlier try
        if (r.status != 201 && r.status != 200) {
            throw new Exception(r.status + " " + new JSONObject(r.body.isEmpty() ? "{}" : r.body).optString("message"));
        }
    }

    private static byte[] readAll(File f) throws Exception {
        try (InputStream in = new FileInputStream(f)) {
            java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
            return b.toByteArray();
        }
    }
}
