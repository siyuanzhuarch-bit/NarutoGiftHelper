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

    /** After a run with a problem: report + evidence to the private repo, if a token is saved. */
    static void uploadAsync(Context c, RunReport r) {
        if (!uploadConfigured(c) || RunReport.OK.equals(r.overall())) return;
        new Thread(() -> Log.app(c, "上传诊断：" + upload(c, r)), "diag-upload").start();
    }

    static String upload(Context c, RunReport r) {
        SharedPreferences p = Prefs.of(c);
        String token = p.getString(Prefs.TOKEN, "");
        String repo = p.getString(Prefs.DIAG_REPO, Prefs.DEFAULT_DIAG_REPO);
        if (token.isEmpty()) return "没有填写 token";
        String day = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.CHINA).format(new java.util.Date(r.start));
        String dir = "runs/" + day + "/" + r.id + "/";
        try {
            put(token, repo, dir + "report.md", r.full(c).getBytes(StandardCharsets.UTF_8), "run " + r.id);
            put(token, repo, dir + "report.json", r.json().toString(2).getBytes(StandardCharsets.UTF_8), "run " + r.id);
            File[] files = Diag.runDir(c, r.id).listFiles();
            int n = 2;
            if (files != null) {
                for (File f : files) {
                    put(token, repo, dir + "evidence/" + f.getName(), readAll(f), "run " + r.id);
                    n++;
                }
            }
            return "已上传 " + n + " 个文件到 " + repo + "/" + dir;
        } catch (Exception e) {
            return "上传失败：" + e.getMessage();
        }
    }

    static String testToken(Context c) {
        SharedPreferences p = Prefs.of(c);
        String repo = p.getString(Prefs.DIAG_REPO, Prefs.DEFAULT_DIAG_REPO);
        try {
            Reply r = http("GET", "https://api.github.com/repos/" + repo, p.getString(Prefs.TOKEN, ""), null);
            if (r.status == 200) return "token 可用，能访问 " + repo;
            if (r.status == 401) return "token 无效或已过期";
            if (r.status == 404) return "找不到仓库 " + repo + "，或 token 没有这个仓库的权限";
            return "检查失败（" + r.status + "）";
        } catch (Exception e) {
            return "检查失败：" + e.getMessage();
        }
    }

    private static void put(String token, String repo, String path, byte[] data, String msg) throws Exception {
        StringBuilder enc = new StringBuilder();
        for (String part : path.split("/")) {
            if (enc.length() > 0) enc.append('/');
            enc.append(URLEncoder.encode(part, "UTF-8").replace("+", "%20"));
        }
        JSONObject body = new JSONObject();
        body.put("message", msg);
        body.put("content", Base64.encodeToString(data, Base64.NO_WRAP));
        Reply r = http("PUT", "https://api.github.com/repos/" + repo + "/contents/" + enc, token, body.toString());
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
