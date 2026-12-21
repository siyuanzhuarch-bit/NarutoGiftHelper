package com.siyuan.giftclaim;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** One screen: status, the big 一键领取 button, platforms, last result, and the support tools. */
public class MainActivity extends Activity {
    static final String EXTRA_REPORT = "report";

    private LinearLayout root;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        FrameLayout frame = new FrameLayout(this);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(this, 16);
        root.setPadding(pad, Ui.dp(this, 22), pad, Ui.dp(this, 28));
        int maxW = Ui.dp(this, 560);
        int w = Math.min(maxW, getResources().getDisplayMetrics().widthPixels);
        frame.addView(root, new FrameLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL));
        scroll.addView(frame);
        setContentView(scroll);
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
        Net.dailyCheck(this, () -> runOnUiThread(this::refresh));
        if (Net.uploadConfigured(this) && Net.pendingCount(this) > 0) {
            new Thread(() -> {
                Net.uploadPending(this);
                runOnUiThread(this::refresh);
            }, "diag-retry").start();
        }
    }

    private void handleIntent(Intent intent) {
        long id = intent == null ? 0 : intent.getLongExtra(EXTRA_REPORT, 0);
        if (id == 0) return;
        intent.removeExtra(EXTRA_REPORT);
        for (RunReport r : RunReport.history(this)) {
            if (r.id == id) {
                root.post(() -> showResult(r, true));
                break;
            }
        }
    }

    // ------------------------------------------------------------------ screen

    private void refresh() {
        root.removeAllViews();
        Rules rules = Rules.load(this);
        SharedPreferences p = Prefs.of(this);

        TextView title = Ui.bold(this, "火影礼包助手", 24, Ui.WHITE);
        root.addView(title);
        Ui.add(root, Ui.text(this, "App " + Rules.appVersion(this) + " · 领取规则 v" + rules.version()
                + "（" + rules.source + "）", 13, Ui.MUTED), 2);

        String tag = p.getString(Prefs.UPDATE_TAG, "");
        if (!tag.isEmpty() && Net.newer(tag, Rules.appVersion(this))) {
            LinearLayout up = Ui.card(this);
            up.addView(Ui.bold(this, "有新版本 " + tag, 15, Ui.AMBER));
            Ui.add(up, Ui.text(this, "下载后直接安装，会覆盖旧版，设置和记录都保留。", 13, Ui.MUTED), 4);
            Ui.add(up, Ui.button(this, "下载新版", true, () -> open(p.getString(Prefs.UPDATE_URL, Net.LATEST_APK))), 10);
            Ui.add(root, up, 14);
        }

        // service status
        LinearLayout st = Ui.card(this);
        if (GiftService.ready()) {
            st.addView(Ui.bold(this, "✅ 无障碍已开启，可以领了", 15, Ui.GREEN));
        } else if (GiftService.enabledInSettings(this)) {
            st.addView(Ui.bold(this, "⏳ 无障碍已打开，正在连接", 15, Ui.AMBER));
            Ui.add(st, Ui.text(this, "如果一直是这样，到设置里把它关掉再打开一次。", 13, Ui.MUTED), 4);
            Ui.add(st, Ui.button(this, "去无障碍设置", false, this::openAccessibility), 10);
        } else {
            st.addView(Ui.bold(this, "第一步：开启无障碍", 15, Ui.AMBER));
            Ui.add(st, Ui.text(this, "App 要靠它看屏幕上的字、替你点按钮。只在你点「一键领取」时工作。", 13, Ui.MUTED), 4);
            Ui.add(st, Ui.button(this, "去开启（照着说明点）", true, this::showEnableGuide), 10);
        }
        Ui.add(root, st, 14);

        // the big button
        TextView go = Ui.button(this, "一键领取", true, this::startAll);
        go.setTextSize(22);
        go.setMinHeight(Ui.dp(this, 72));
        if (!GiftService.ready()) go.setAlpha(0.45f);
        Ui.add(root, go, 14);
        Ui.add(root, Ui.text(this, "运行中点屏幕右侧的「停止」随时停下（音量下键在多数手机上也能停）。", 12, Ui.MUTED), 6);

        // platforms
        LinearLayout pc = Ui.card(this);
        pc.addView(Ui.bold(this, "要领的平台（按这个顺序）", 15, Ui.WHITE));
        for (JSONObject pl : rules.platforms()) {
            String id = pl.optString("id");
            LinearLayout row = Ui.row(this);
            CheckBox cb = new CheckBox(this);
            cb.setText(pl.optString("name"));
            cb.setTextColor(Ui.WHITE);
            cb.setTextSize(15);
            cb.setChecked(Prefs.enabled(this, id, pl.optBoolean("enabled", true)));
            cb.setOnCheckedChangeListener((b, on) -> Prefs.setEnabled(this, id, on));
            Ui.addWeighted(row, cb, 1, 0);
            TextView one = Ui.button(this, "只跑这个", false, () -> startOnly(id));
            one.setTextSize(13);
            one.setMinHeight(Ui.dp(this, 38));
            row.addView(one);
            Ui.add(pc, row, 6);
            String miss = missingApp(pl);
            if (miss != null) Ui.add(pc, Ui.text(this, "   " + miss, 12, Ui.RED), 0);
        }
        Ui.add(root, pc, 14);

        // last result
        RunReport last = RunReport.last(this);
        LinearLayout lc = Ui.card(this);
        if (last == null) {
            lc.addView(Ui.bold(this, "还没有运行记录", 15, Ui.MUTED));
        } else {
            lc.addView(Ui.bold(this, "上次 " + last.when() + "  " + icon(last.overall()), 15, Ui.WHITE));
            Ui.add(lc, Ui.text(this, last.summary(), 13, Ui.MUTED), 6);
            LinearLayout r1 = Ui.row(this);
            Ui.addWeighted(r1, Ui.button(this, "复制报告", false, () -> copyReport(last)), 1, 0);
            Ui.addWeighted(r1, Ui.button(this, "发诊断包", false, () -> share(last)), 1, 8);
            Ui.add(lc, r1, 10);
            Ui.add(lc, Ui.button(this, "历史记录（最近 30 次）", false, this::showHistory), 8);
        }
        Ui.add(root, lc, 14);

        // one-tap entry points
        LinearLayout ec = Ui.card(this);
        ec.addView(Ui.bold(this, "更快的启动方式", 15, Ui.WHITE));
        Ui.add(ec, Ui.text(this, "桌面放一个「一键领取」图标，以后点它就开始，不用进 App。下拉快捷开关里也可以加「一键领礼包」。", 13, Ui.MUTED), 4);
        Ui.add(ec, Ui.button(this, "在桌面放「一键领取」图标", false, this::pinShortcut), 10);
        Ui.add(root, ec, 14);

        // support
        LinearLayout sc = Ui.card(this);
        sc.addView(Ui.bold(this, "售后与维护", 15, Ui.WHITE));
        LinearLayout a = Ui.row(this);
        Ui.addWeighted(a, Ui.button(this, "体检", false, this::showCheckup), 1, 0);
        Ui.addWeighted(a, Ui.button(this, "检查更新", false, this::checkUpdate), 1, 8);
        Ui.add(sc, a, 10);
        LinearLayout b = Ui.row(this);
        Ui.addWeighted(b, Ui.button(this, "更新领取规则", false, this::updateRules), 1, 0);
        Ui.addWeighted(b, Ui.button(this, "自动上传设置", false, this::showUploadSettings), 1, 8);
        Ui.add(sc, b, 8);
        LinearLayout c = Ui.row(this);
        Ui.addWeighted(c, Ui.button(this, "使用说明", false, this::showHelp), 1, 0);
        Ui.addWeighted(c, Ui.button(this, "恢复内置规则", false, this::resetRules), 1, 8);
        Ui.add(sc, c, 8);
        String up = p.getString(Prefs.UPLOAD_LAST, "");
        Ui.add(sc, Ui.text(this, Net.uploadConfigured(this)
                ? "自动上传已开启。上次：" + (up.isEmpty() ? "还没有" : up)
                        + (Net.pendingCount(this) > 0 ? "（还有 " + Net.pendingCount(this) + " 次等待补传）" : "")
                : "出问题时截图和屏幕文字会自动存在设备里。点「发诊断包」发给我，或在「自动上传设置」里打开。", 12,
                up.startsWith("❌") ? Ui.RED : Ui.MUTED), 10);
        Ui.add(root, sc, 14);
    }

    private static String icon(String status) {
        switch (status) {
            case RunReport.OK: return "✅ 全部完成";
            case RunReport.WARN: return "⚠️ 有提醒";
            case RunReport.STOPPED: return "⏹ 中途停止";
            default: return "❌ 有失败";
        }
    }

    private String missingApp(JSONObject pl) {
        JSONObject chk = pl.optJSONObject("check");
        if (chk == null) return null;
        List<String> pk = new ArrayList<>();
        JSONArray a = chk.optJSONArray("packages");
        if (a != null) for (int i = 0; i < a.length(); i++) pk.add(a.optString(i));
        return GiftService.installedPackage(this, chk.optString("app"), pk) == null
                ? "手机上没找到「" + chk.optString("app") + "」" : null;
    }

    // ------------------------------------------------------------------ run

    private void startAll() {
        if (!GiftService.ready()) {
            showEnableGuide();
            return;
        }
        List<String> ids = Launch.enabledIds(this);
        if (Prefs.today().equals(Prefs.of(this).getString(Prefs.LAST_DAY, ""))) {
            dialog().setTitle("今天已经领过一次")
                    .setMessage("再跑一次没有坏处，已领的会显示已领取。要再跑吗？")
                    .setPositiveButton("再跑一次", (d, w) -> Launch.start(this, ids, "按钮（重复）"))
                    .setNegativeButton("算了", null).show();
            return;
        }
        Launch.start(this, ids, "按钮");
    }

    private void startOnly(String id) {
        if (!GiftService.ready()) {
            showEnableGuide();
            return;
        }
        Launch.start(this, Collections.singletonList(id), "单独测试");
    }

    private void showResult(RunReport r, boolean justFinished) {
        AlertDialog.Builder b = dialog()
                .setTitle((justFinished ? "领取结束  " : r.when() + "  ") + icon(r.overall()))
                .setMessage(r.summary() + (RunReport.OK.equals(r.overall()) ? ""
                        : "\n\n没成功的地方已自动保存截图和屏幕文字。点「复制报告」粘贴给我，就能定位。"))
                .setPositiveButton("好", null);
        if (!RunReport.OK.equals(r.overall())) {
            b.setNeutralButton("复制报告", (d, w) -> copyReport(r));
            b.setNegativeButton("发诊断包", (d, w) -> share(r));
        }
        b.show();
    }

    private void showHistory() {
        List<RunReport> h = RunReport.history(this);
        String[] items = new String[h.size()];
        for (int i = 0; i < h.size(); i++) {
            RunReport r = h.get(i);
            StringBuilder s = new StringBuilder(r.when()).append("  ");
            for (RunReport.Platform p : r.platforms) s.append(p.icon()).append(p.name).append(' ');
            items[i] = s.toString();
        }
        dialog().setTitle("历史记录").setItems(items, (d, w) -> showResult(h.get(w), false))
                .setPositiveButton("关闭", null).show();
    }

    private void copyReport(RunReport r) {
        ClipboardManager cm = getSystemService(ClipboardManager.class);
        cm.setPrimaryClip(ClipData.newPlainText("火影礼包报告", r.full(this)));
        Launch.toast(this, "报告已复制，粘贴给 Claude 或 GPT 就行");
    }

    private void share(RunReport r) {
        new Thread(() -> {
            try {
                File zip = Diag.zip(this, r);
                runOnUiThread(() -> startActivity(Diag.shareIntent(this, zip)));
            } catch (Exception e) {
                runOnUiThread(() -> Launch.toast(this, "打包失败：" + e.getMessage()));
            }
        }).start();
    }

    // ------------------------------------------------------------------ setup & support

    private void showEnableGuide() {
        dialog().setTitle("开启无障碍（只需一次）")
                .setMessage("1. 点「去设置」，在列表里找「火影礼包助手」（可能在「已下载的应用」或「已安装的服务」里）。\n\n"
                        + "2. 打开开关，确认。\n\n"
                        + "3. 如果开关是灰色、提示「受限设置」：点「应用信息」，右上角 ⋮ 里选「允许受限制的设置」，再回去打开开关。\n\n"
                        + "4. 建议在「应用信息 → 电池」里选「不限制」，免得系统偷偷把服务关掉。")
                .setPositiveButton("去设置", (d, w) -> openAccessibility())
                .setNeutralButton("应用信息", (d, w) -> openAppInfo())
                .setNegativeButton("取消", null).show();
    }

    private void openAccessibility() {
        startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
    }

    private void openAppInfo() {
        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
    }

    private void pinShortcut() {
        ShortcutManager sm = getSystemService(ShortcutManager.class);
        if (sm == null || !sm.isRequestPinShortcutSupported()) {
            Launch.toast(this, "这个桌面不支持添加快捷方式。可以长按 App 图标，把「一键领取」拖到桌面");
            return;
        }
        int iconId = getResources().getIdentifier("icon", "drawable", getPackageName());
        ShortcutInfo info = new ShortcutInfo.Builder(this, "claim_pin")
                .setShortLabel("一键领取").setLongLabel("火影礼包一键领取")
                .setIcon(Icon.createWithResource(this, iconId))
                .setIntent(new Intent(this, StartActivity.class).setAction(Intent.ACTION_VIEW))
                .build();
        sm.requestPinShortcut(info, null);
    }

    private void showCheckup() {
        StringBuilder b = new StringBuilder();
        b.append(GiftService.ready() ? "✅ 无障碍：已连接\n" : GiftService.enabledInSettings(this)
                ? "⚠️ 无障碍：已打开但没连上，关掉再打开一次\n" : "❌ 无障碍：没开\n");
        b.append(Build.VERSION.SDK_INT >= 30 ? "✅ 出问题时能自动截图\n" : "⚠️ 安卓 11 以下不能自动截图，只保存屏幕文字\n");
        PowerManager pm = getSystemService(PowerManager.class);
        b.append(pm != null && pm.isIgnoringBatteryOptimizations(getPackageName())
                ? "✅ 电池：不限制\n" : "⚠️ 电池：受系统省电管理，服务可能被关掉（建议改成不限制）\n");
        for (JSONObject pl : Rules.load(this).platforms()) {
            String miss = missingApp(pl);
            b.append(miss == null ? "✅ " + pl.optString("name") + "：已安装\n" : "❌ " + pl.optString("name") + "：" + miss + "\n");
        }
        Rules r = Rules.load(this);
        b.append("ℹ️ App ").append(Rules.appVersion(this)).append("，规则 v").append(r.version()).append("（").append(r.source).append("）\n");
        b.append(Net.uploadConfigured(this) ? "✅ 诊断自动上传：已设置\n" : "ℹ️ 诊断自动上传：没设置（可选）\n");
        b.append("ℹ️ ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append("，安卓 ").append(Build.VERSION.RELEASE);
        dialog().setTitle("体检").setMessage(b.toString())
                .setPositiveButton("好", null)
                .setNeutralButton("电池设置", (d, w) -> {
                    try {
                        startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                    } catch (RuntimeException e) {
                        openAppInfo();
                    }
                })
                .setNegativeButton("无障碍设置", (d, w) -> openAccessibility()).show();
    }

    private void checkUpdate() {
        Launch.toast(this, "正在检查…");
        new Thread(() -> {
            String msg = Net.checkUpdate(this);
            runOnUiThread(() -> {
                refresh();
                String tag = Prefs.of(this).getString(Prefs.UPDATE_TAG, "");
                AlertDialog.Builder b = dialog().setTitle("检查更新").setMessage(msg).setPositiveButton("好", null);
                if (!tag.isEmpty()) {
                    b.setNegativeButton("下载新版", (d, w) -> open(Prefs.of(this).getString(Prefs.UPDATE_URL, Net.LATEST_APK)));
                }
                b.setNeutralButton("发布页", (d, w) -> open(Net.RELEASES_PAGE));
                b.show();
            });
        }).start();
    }

    private void updateRules() {
        Launch.toast(this, "正在获取最新的领取规则…");
        new Thread(() -> {
            String msg = Net.updateRules(this);
            runOnUiThread(() -> {
                refresh();
                dialog().setTitle("领取规则").setMessage(msg).setPositiveButton("好", null).show();
            });
        }).start();
    }

    private void resetRules() {
        dialog().setTitle("恢复内置规则")
                .setMessage("删掉在线下载的规则，改用安装包里自带的那份。一般只在在线规则出问题时用。")
                .setPositiveButton("恢复", (d, w) -> {
                    Rules.resetToBundled(this);
                    refresh();
                })
                .setNegativeButton("取消", null).show();
    }

    private void showUploadSettings() {
        SharedPreferences p = Prefs.of(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(this, 20);
        box.setPadding(pad, Ui.dp(this, 8), pad, 0);
        box.addView(Ui.text(this, "填好后，每次运行完都会把报告（出问题时还有截图）传到你的私有仓库，Claude 和 GPT 直接看，你不用手动发。token 只存在这台设备上。\n\n"
                + "① 点「建私有仓库」，名字保持 NarutoGiftHelper-diag，选 Private，勾上 Add a README，创建。\n"
                + "② 点「生成 token」：Repository access 选 Only select repositories → 选这个仓库；Permissions 里 Contents 选 Read and write；有效期选最长；生成后复制。\n"
                + "③ 粘贴到下面，点「保存并测试」。", 13, Ui.MUTED));
        LinearLayout links = Ui.row(this);
        Ui.addWeighted(links, Ui.button(this, "① 建私有仓库", false,
                () -> open("https://github.com/new?name=NarutoGiftHelper-diag&visibility=private")), 1, 0);
        Ui.addWeighted(links, Ui.button(this, "② 生成 token", false,
                () -> open("https://github.com/settings/personal-access-tokens/new")), 1, 8);
        Ui.add(box, links, 10);
        EditText token = new EditText(this);
        token.setHint(p.getString(Prefs.TOKEN, "").isEmpty() ? "③ 粘贴 token（github_pat_…）" : "已保存（留空不改）");
        token.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        Ui.add(box, token, 10);
        EditText repo = new EditText(this);
        repo.setText(p.getString(Prefs.DIAG_REPO, Prefs.DEFAULT_DIAG_REPO));
        repo.setSingleLine(true);
        Ui.add(box, Ui.text(this, "上传到哪个仓库（必须是私有）", 12, Ui.MUTED), 8);
        Ui.add(box, repo, 2);
        CheckBox auto = new CheckBox(this);
        auto.setText("自动上传");
        auto.setChecked(p.getBoolean(Prefs.AUTO_UPLOAD, true));
        Ui.add(box, auto, 6);
        CheckBox onlyProblems = new CheckBox(this);
        onlyProblems.setText("只在出问题时上传");
        onlyProblems.setChecked(p.getBoolean(Prefs.UPLOAD_PROBLEMS_ONLY, false));
        Ui.add(box, onlyProblems, 0);
        Ui.add(box, Ui.text(this, "上次上传：" + p.getString(Prefs.UPLOAD_LAST, "还没有")
                + (Net.pendingCount(this) > 0 ? "\n等待补传：" + Net.pendingCount(this) + " 次运行" : ""), 12, Ui.MUTED), 6);
        Runnable save = () -> {
            SharedPreferences.Editor e = p.edit();
            String t = token.getText().toString().trim();
            if (!t.isEmpty()) e.putString(Prefs.TOKEN, t);
            String r = repo.getText().toString().trim();
            e.putString(Prefs.DIAG_REPO, r.isEmpty() ? Prefs.DEFAULT_DIAG_REPO : r);
            e.putBoolean(Prefs.AUTO_UPLOAD, auto.isChecked())
                    .putBoolean(Prefs.UPLOAD_PROBLEMS_ONLY, onlyProblems.isChecked()).apply();
        };
        ScrollView sv = new ScrollView(this);
        sv.addView(box);
        dialog().setTitle("自动上传诊断").setView(sv)
                .setPositiveButton("保存并测试", (d, w) -> {
                    save.run();
                    Launch.toast(this, "正在测试…");
                    new Thread(() -> {
                        String msg = Net.testToken(this);
                        runOnUiThread(() -> {
                            refresh();
                            AlertDialog.Builder b2 = dialog().setTitle("测试结果").setMessage(msg).setPositiveButton("好", null);
                            RunReport last = RunReport.last(this);
                            if (msg.startsWith("✅") && last != null) {
                                b2.setNeutralButton("顺便上传上次报告", (d2, w2) -> uploadNow(last));
                            }
                            b2.show();
                        });
                    }).start();
                })
                .setNeutralButton("清除 token", (d, w) -> {
                    p.edit().remove(Prefs.TOKEN).apply();
                    refresh();
                })
                .setNegativeButton("取消", null).show();
    }

    private void uploadNow(RunReport r) {
        Launch.toast(this, "正在上传…");
        new Thread(() -> {
            String msg = Net.upload(this, r);
            Prefs.of(this).edit().putString(Prefs.UPLOAD_LAST, (msg.startsWith("已上传") ? "✅ " : "❌ ") + Log.now() + " " + msg).apply();
            runOnUiThread(() -> {
                refresh();
                dialog().setTitle("上传").setMessage(msg).setPositiveButton("好", null).show();
            });
        }).start();
    }

    private void showHelp() {
        dialog().setTitle("使用说明")
                .setMessage("【每天怎么用】\n点「一键领取」（或桌面的「一键领取」图标），然后放下手机等它跑完。全程大约 3～5 分钟，跑完会弹出结果。\n\n"
                        + "【运行时别碰屏幕】\n它在模拟你的手指点按钮。想停就点屏幕右侧的「停止」，多数手机按音量下键也行。\n\n"
                        + "【福利站小程序】\n它会回到桌面，在「文件夹」里找「火影忍者手游情报社」图标打开。图标位置不要乱挪，名字也别改。\n\n"
                        + "【结果怎么看】\n✅ 完成　⚠️ 有提醒（常见是今天已领过）　❌ 某一步没找到按钮。\n\n"
                        + "【出问题了】\n失败时会自动保存当时的截图和屏幕文字。点「复制报告」粘贴给 Claude，或「发诊断包」把压缩包发过去。平台改版导致的问题一般只需更新领取规则，App 会每天自动检查，不用重装。\n\n"
                        + "【安全】\n只点领取类按钮，不碰充值、不读密码。验证码和登录需要你自己来。")
                .setPositiveButton("知道了", null).show();
    }

    private void open(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (RuntimeException e) {
            Launch.toast(this, "打不开链接：" + url);
        }
    }

    private AlertDialog.Builder dialog() {
        return new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert);
    }
}
