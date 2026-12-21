package com.siyuan.giftclaim;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * The claiming steps live in rules.json, not in the code. The app carries one copy and can
 * download a newer one from the GitHub repo, so when an app changes a button the fix is a
 * rules update instead of a new install. A downloaded copy is used only if it is newer and
 * this app is new enough for it (minApp).
 */
final class Rules {
    static final String RAW_URL =
            "https://raw.githubusercontent.com/siyuanzhuarch-bit/NarutoGiftHelper/main/rules/rules.json";

    final JSONObject json;
    final String source;   // "内置" or "在线更新"

    private Rules(JSONObject json, String source) {
        this.json = json;
        this.source = source;
    }

    int version() { return json.optInt("version", 0); }

    String updated() { return json.optString("updated", ""); }

    List<JSONObject> platforms() {
        List<JSONObject> out = new ArrayList<>();
        JSONArray a = json.optJSONArray("platforms");
        if (a == null) return out;
        for (int i = 0; i < a.length(); i++) {
            JSONObject p = a.optJSONObject(i);
            if (p != null) out.add(p);
        }
        return out;
    }

    JSONObject platform(String id) {
        for (JSONObject p : platforms()) if (id.equals(p.optString("id"))) return p;
        return null;
    }

    static Rules load(Context c) {
        Rules bundled = bundled(c);
        Rules cached = cached(c);
        if (cached != null && cached.version() > bundled.version()
                && cached.json.optInt("minApp", 0) <= appCode(c)) {
            return cached;
        }
        return bundled;
    }

    static Rules bundled(Context c) {
        try (InputStream in = c.getAssets().open("rules.json")) {
            return new Rules(new JSONObject(read(in)), "内置");
        } catch (Exception e) {
            throw new IllegalStateException("内置规则损坏：" + e);
        }
    }

    private static Rules cached(Context c) {
        File f = cacheFile(c);
        if (!f.exists()) return null;
        try (InputStream in = new FileInputStream(f)) {
            JSONObject j = new JSONObject(read(in));
            validate(j);
            return new Rules(j, "在线更新");
        } catch (Exception e) {
            Log.app(c, "已下载的规则无效，改用内置规则：" + e);
            return null;
        }
    }

    static File cacheFile(Context c) { return new File(c.getFilesDir(), "rules.json"); }

    /** Saves downloaded rules if they are valid, newer and fit this app. Returns a message for the user. */
    static String offer(Context c, String body) {
        JSONObject j;
        try {
            j = new JSONObject(body);
            validate(j);
        } catch (Exception e) {
            return "在线规则格式有问题，没有使用（" + e.getMessage() + "）";
        }
        Rules current = load(c);
        int v = j.optInt("version", 0);
        if (j.optInt("minApp", 0) > appCode(c)) return "在线规则 v" + v + " 需要新版 App，请先更新 App";
        if (v <= current.version()) return "领取规则已是最新（v" + current.version() + "）";
        try (FileOutputStream out = new FileOutputStream(cacheFile(c))) {
            out.write(body.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            return "保存在线规则失败：" + e;
        }
        Log.app(c, "领取规则更新到 v" + v);
        return "领取规则已更新到 v" + v + "（" + j.optString("note", "") + "）";
    }

    static void resetToBundled(Context c) {
        cacheFile(c).delete();
    }

    /** Minimal structural check, so a broken download can never replace working rules. */
    static void validate(JSONObject j) throws Exception {
        JSONArray a = j.getJSONArray("platforms");
        if (a.length() == 0) throw new Exception("没有平台");
        for (int i = 0; i < a.length(); i++) {
            JSONObject p = a.getJSONObject(i);
            p.getString("id");
            p.getString("name");
            checkSteps(p.getJSONArray("steps"));
        }
    }

    private static void checkSteps(JSONArray steps) throws Exception {
        for (int i = 0; i < steps.length(); i++) {
            JSONObject s = steps.getJSONObject(i);
            String op = s.getString("op");
            if (!Engine.OPS.contains(op)) throw new Exception("未知步骤 " + op);
            for (String k : new String[]{"then", "else", "each"}) {
                if (s.has(k)) checkSteps(s.getJSONArray(k));
            }
        }
    }

    static int appCode(Context c) {
        try {
            android.content.pm.PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return android.os.Build.VERSION.SDK_INT >= 28 ? (int) pi.getLongVersionCode() : pi.versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    static String appVersion(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    static String read(InputStream in) throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        return new String(b.toByteArray(), StandardCharsets.UTF_8);
    }
}
