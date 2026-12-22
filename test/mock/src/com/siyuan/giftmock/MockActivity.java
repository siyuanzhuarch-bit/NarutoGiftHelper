package com.siyuan.giftmock;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * A fake gift app for the emulator test. Every tap that lands on a target writes
 * "MOCK <name>" to Logcat, so the test can prove the helper really pressed it.
 * Pages: home (image entry without text + 游戏礼包) → 任务列表 (一键领取, 去完成, 领取 ×3 far down,
 * 活跃度 chests) → 帖子详情.
 */
public class MockActivity extends Activity {
    static void mark(String what) { Log.i("GiftMock", "MOCK " + what); }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        String page = getIntent().getStringExtra("page");
        if ("tasks".equals(page)) tasks();
        else if ("detail".equals(page)) detail();
        else home();
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(16), dp(16), dp(16), dp(16));
        l.setBackgroundColor(Color.WHITE);
        return l;
    }

    private TextView label(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(18);
        t.setTextColor(Color.BLACK);
        return t;
    }

    /** Text drawn on a canvas: nothing for accessibility to read, only OCR can find it. */
    private View drawn(String text, int bg, Runnable onClick) {
        View v = new View(this) {
            final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);

            @Override
            protected void onDraw(android.graphics.Canvas c) {
                c.drawColor(bg);
                p.setColor(Color.WHITE);
                p.setTextSize(dp(22));
                p.setTextAlign(android.graphics.Paint.Align.CENTER);
                c.drawText(text, getWidth() / 2f, getHeight() / 2f + dp(8), p);
            }
        };
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        if (onClick != null) v.setOnClickListener(x -> onClick.run());
        return v;
    }

    private Button button(String s, Runnable r) {
        Button b = new Button(this);
        b.setText(s);
        b.setOnClickListener(v -> r.run());
        return b;
    }

    private void home() {
        LinearLayout l = column();
        l.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        if (getIntent().getBooleanExtra("fromBanner", false)) mark("banner-opened");
        l.addView(button("顶部按钮", () -> mark("top-button")));
        l.addView(label("礼包测试首页"));
        // An image entry with no text and no description: only reachable by tapNear from its label.
        View image = new View(this);
        image.setBackgroundColor(0xffff9800);
        image.setOnClickListener(v -> {
            mark("image");
            v.setBackgroundColor(0xff4caf50);
        });
        l.addView(image, new LinearLayout.LayoutParams(dp(220), dp(120)));
        l.addView(label("图片入口"), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        l.addView(button("同意", () -> mark("agree")));
        TextView slow = label("");
        l.addView(button("慢加载", () -> {
            slow.setText("加载中");
            slow.postDelayed(() -> slow.setText("慢速礼包到了"), 6000);
        }));
        l.addView(slow);
        l.addView(button("弹消息", () -> {
            android.app.NotificationManager nm = getSystemService(android.app.NotificationManager.class);
            nm.createNotificationChannel(new android.app.NotificationChannel("msg", "msg",
                    android.app.NotificationManager.IMPORTANCE_HIGH));
            nm.notify(1, new android.app.Notification.Builder(this, "msg")
                    .setSmallIcon(android.R.drawable.ic_dialog_email).setContentTitle("微信").setContentText("你好")
                    .setContentIntent(android.app.PendingIntent.getActivity(this, 1,
                            new Intent(this, MockActivity.class).putExtra("fromBanner", true),
                            android.app.PendingIntent.FLAG_IMMUTABLE)).build());
            mark("banner-posted");
        }));
        l.addView(button("游戏礼包", () -> {
            mark("gift-entry");
            startActivity(new Intent(this, MockActivity.class).putExtra("page", "tasks"));
        }));
        setContentView(l);
        // an ad popup like 掌上道聚城's: picture and button drawn, no close text; Back closes it
        android.app.Dialog ad = new android.app.Dialog(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.addView(drawn("荣耀再起 震撼首发", 0xff5d4037, null), new LinearLayout.LayoutParams(dp(420), dp(240)));
        box.addView(drawn("立即前往", 0xffff9800, () -> mark("ad-clicked")), new LinearLayout.LayoutParams(dp(420), dp(70)));
        ad.setContentView(box);
        ad.setOnCancelListener(d -> mark("ad-closed"));
        ad.show();
    }

    private void tasks() {
        ScrollView sv = new ScrollView(this);
        LinearLayout l = column();
        l.addView(label("任务列表"));
        l.addView(drawn("签到礼包", 0xff3f51b5, () -> mark("ocr-tap")), new LinearLayout.LayoutParams(dp(260), dp(64)));
        // a game row that rearranges 300 ms after it appears (QQ浏览器 12-22: the tap hit 异人之下)
        LinearLayout games = new LinearLayout(this);
        games.setOrientation(LinearLayout.HORIZONTAL);
        Button naruto = button("火影忍者", () -> mark("chip-naruto"));
        Button other = button("异人之下", () -> mark("chip-other"));
        l.addView(button("显示游戏", () -> {
            games.removeAllViews();
            games.addView(naruto);
            games.addView(other);
            games.postDelayed(() -> {
                games.removeAllViews();
                games.addView(other);
                games.addView(naruto);
            }, 300);
        }));
        l.addView(games);
        l.addView(button("一键领取", () -> {
            mark("one-click");
            new AlertDialog.Builder(this).setMessage("领取成功").show();
        }));
        // a task row: name on the left, 去完成 on the right
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        TextView name = label("今日浏览1个帖子");
        row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button go = button("去完成", () -> {
            mark("go-detail");
            startActivity(new Intent(this, MockActivity.class).putExtra("page", "detail"));
        });
        row.addView(go);
        l.addView(row);
        // far down: needs scrolling
        View gap = new View(this);
        l.addView(gap, new LinearLayout.LayoutParams(10, dp(900)));
        for (int i = 1; i <= 3; i++) {
            final int n = i;
            LinearLayout r = new LinearLayout(this);
            r.addView(label("今日任务" + n + "  "));
            Button b = new Button(this);
            b.setText("领取");
            b.setOnClickListener(v -> {
                if ("领取".contentEquals(b.getText())) {
                    mark("claim" + n);
                    b.setText("已领取");
                }
            });
            r.addView(b);
            l.addView(r);
        }
        // chests: labels 40 / 60 / 100 under text-less boxes, "活跃度" with its value 60 on the left
        LinearLayout chests = new LinearLayout(this);
        chests.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.VERTICAL);
        left.addView(label("活跃度"));
        left.addView(label("60"));
        chests.addView(left, new LinearLayout.LayoutParams(dp(90), ViewGroup.LayoutParams.WRAP_CONTENT));
        for (String v : new String[]{"40", "60", "100"}) {
            LinearLayout c = new LinearLayout(this);
            c.setOrientation(LinearLayout.VERTICAL);
            View box = new View(this);
            box.setBackgroundColor(0xff9c27b0);
            box.setOnClickListener(x -> {
                mark("chest" + v);
                new AlertDialog.Builder(this).setTitle("温馨提示").setMessage("确认领取？")
                        .setPositiveButton("确认", (d, w) -> {
                            mark("chest-confirm" + v);
                            new AlertDialog.Builder(this).setMessage("获得奖励")
                                    .setPositiveButton("我知道了", (d2, w2) -> mark("chest-ok" + v)).show();
                        }).setNegativeButton("取消", null).show();
            });
            c.addView(box, new LinearLayout.LayoutParams(dp(56), dp(56)));
            TextView t = label(v);
            c.addView(t);
            chests.addView(c, new LinearLayout.LayoutParams(dp(90), ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        l.addView(chests);
        View tail = new View(this);
        l.addView(tail, new LinearLayout.LayoutParams(10, dp(300)));
        sv.addView(l);
        setContentView(sv);
    }

    private void detail() {
        LinearLayout l = column();
        l.addView(label("帖子详情"));
        l.addView(label("【测试帖】一篇帖子"));
        setContentView(l);
        mark("detail-open");
    }
}
