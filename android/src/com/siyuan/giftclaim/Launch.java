package com.siyuan.giftclaim;

import android.content.Context;
import android.content.Intent;
import android.widget.Toast;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Starting a run from the desktop shortcut, the quick-settings tile or the app. */
final class Launch {
    private static long lastPrompt;

    private Launch() {}

    static List<String> enabledIds(Context c) {
        List<String> ids = new ArrayList<>();
        for (JSONObject p : Rules.load(c).platforms()) {
            String id = p.optString("id");
            if (Prefs.enabled(c, id, p.optBoolean("enabled", true))) ids.add(id);
        }
        return ids;
    }

    /** From the shortcut or tile: no dialog possible, so a second tap within 10 s confirms a repeat run. */
    static void quick(Context c, String trigger) {
        GiftService s = GiftService.instance;
        if (s == null) {
            toast(c, "请先在 App 里开启无障碍");
            c.startActivity(new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return;
        }
        if (s.isRunning()) {
            toast(c, "已经在领了，按音量下键可以停止");
            return;
        }
        boolean ranToday = Prefs.today().equals(Prefs.of(c).getString(Prefs.LAST_DAY, ""));
        long now = System.currentTimeMillis();
        if (ranToday && now - lastPrompt > 10_000) {
            lastPrompt = now;
            toast(c, "今天已经领过一次了。10 秒内再点一次就重新跑");
            return;
        }
        start(c, enabledIds(c), trigger);
    }

    static boolean start(Context c, List<String> ids, String trigger) {
        GiftService s = GiftService.instance;
        if (s == null) {
            toast(c, "无障碍服务没连上");
            return false;
        }
        if (ids.isEmpty()) {
            toast(c, "一个平台都没勾选");
            return false;
        }
        if (!s.startRun(ids, trigger)) {
            toast(c, "已经在领了");
            return false;
        }
        toast(c, "开始领取。按音量下键或点右侧「停止」可以随时停");
        return true;
    }

    /** Safe from any thread. */
    static void toast(Context c, String msg) {
        Context app = c.getApplicationContext();
        new android.os.Handler(android.os.Looper.getMainLooper())
                .post(() -> Toast.makeText(app, msg, Toast.LENGTH_LONG).show());
    }
}
