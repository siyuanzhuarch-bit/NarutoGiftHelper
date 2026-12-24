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
        if ("ads".equals(page)) ads();
        else if ("guide".equals(page)) guide();
        else if ("late".equals(page)) late();
        else if ("station".equals(page)) station();
        else if ("sub".equals(page)) sub();
        else if ("role".equals(page)) role();
        else if ("tasks".equals(page)) tasks();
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

    /** An opening ad (white 跳过4 on white, goes away by itself after 9 s), then a popup only its ring closes. */
    private void ads() {
        // full screen, so the ring is cut off by the edge of the screen itself
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        LinearLayout l = column();
        for (String t : new String[]{"互动广告", "已预加载", "现在就来体验", "前倾手机", "跳转第三方", "精彩推荐"}) l.addView(label(t));
        TextView skip = label("跳过4");
        skip.setTextColor(Color.WHITE);
        l.addView(skip);
        Runnable home = () -> {
            LinearLayout p = column();
            p.addView(label("广告后的首页"));
            android.widget.FrameLayout f = new android.widget.FrameLayout(this);
            f.addView(p);
            setContentView(f);
            f.postDelayed(() -> f.addView(new View(this) {
                final android.graphics.Paint q = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);

                { setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO); }

                float r() { return getHeight() * 0.048f; }

                float cy() { return getHeight() * 1.02f; }

                @Override
                protected void onDraw(android.graphics.Canvas c) {
                    c.drawColor(0xff303030);
                    q.setColor(Color.WHITE);
                    q.setStyle(android.graphics.Paint.Style.FILL);
                    q.setTextSize(dp(24));
                    q.setTextAlign(android.graphics.Paint.Align.CENTER);
                    c.drawText("立即前往", getWidth() / 2f, getHeight() * 0.7f, q);
                    q.setStyle(android.graphics.Paint.Style.STROKE);
                    q.setStrokeWidth(dp(2));
                    c.drawCircle(getWidth() / 2f, cy(), r(), q);
                }

                @Override
                public boolean onTouchEvent(android.view.MotionEvent e) {
                    if (e.getAction() == android.view.MotionEvent.ACTION_DOWN) {
                        boolean in = Math.hypot(e.getX() - getWidth() / 2f, e.getY() - cy()) <= r();
                        mark(in ? "ring-closed" : "popup-clicked");
                        if (in) ((ViewGroup) getParent()).removeView(this);
                    }
                    return true;
                }
            }), 1500);
        };
        skip.setOnClickListener(v -> {
            mark("skip");
            home.run();
        });
        setContentView(l);
    }

    @Override
    public void onBackPressed() {
        String page = getIntent().getStringExtra("page");
        if ("late".equals(page) && greyLayer != null && greyLayer.getParent() != null) {
            mark("late-grey-back");
            ((ViewGroup) greyLayer.getParent()).removeView(greyLayer);
        } else if ("ads".equals(page) || "guide".equals(page) || "late".equals(page)) mark(page + "-back");   // Back does nothing here
        else {
            if ("station".equals(page)) mark("station-exit");      // the mini program would be closed
            super.onBackPressed();
        }
    }

    /**
     * 12-23 on the tablet: a new-feature guide only 下一步 closes (掌上道聚城; three pages, same place), then a page
     * whose container carries the button's text while the real button is drawn at the bottom (心悦俱乐部).
     */
    private void guide() {
        android.widget.FrameLayout f = new android.widget.FrameLayout(this);
        LinearLayout p = column();
        p.setContentDescription("一键领取");
        p.setOnClickListener(v -> mark("page-centre"));
        p.addView(label("引导后的首页"));
        p.addView(new View(this), new LinearLayout.LayoutParams(10, 0, 1));
        p.addView(drawn("一键领取", 0xffb08040, () -> mark("real-button")),
                new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(64)));
        f.addView(p);
        android.widget.FrameLayout cover = new android.widget.FrameLayout(this);
        cover.setBackgroundColor(0xcc303030);
        cover.setClickable(true);
        int[] left = {3};
        View next = drawn("下一步", 0xff806000, () -> {
            mark("next");
            if (--left[0] == 0) f.removeView(cover);
        });
        cover.addView(next, new android.widget.FrameLayout.LayoutParams(dp(260), dp(80), android.view.Gravity.CENTER));
        f.addView(cover);
        setContentView(f);
    }

    /**
     * 12-24 on the tablet: 数据加载中 for longer than the rule's timeout, then a grey layer whose popup would
     * arrive 5 s later (掌上道聚城; Back closes it at once), then a popup that swallows the first tap on the entry (心悦俱乐部).
     */
    private View greyLayer;

    private void late() {
        LinearLayout w = column();
        w.addView(label("数据加载中，请稍后..."));
        setContentView(w);
        w.postDelayed(() -> {
            android.widget.FrameLayout f = new android.widget.FrameLayout(this);
            LinearLayout p = column();
            p.addView(label("慢首页"));
            int[] taps = {0};
            p.addView(button("礼包中心", () -> {
                mark("late-entry" + ++taps[0]);
                if (taps[0] == 1) {
                    LinearLayout pop = column();
                    pop.setClickable(true);
                    pop.addView(label("新活动上线"));
                    pop.addView(button("知道了", () -> {
                        mark("late-popup-closed");
                        f.removeView(pop);
                    }));
                    f.addView(pop);
                } else {
                    p.addView(label("礼包页打开了"));
                }
            }));
            f.addView(p);
            android.widget.FrameLayout grey = new android.widget.FrameLayout(this);
            greyLayer = grey;
            grey.setBackgroundColor(0xc0000000);
            grey.setClickable(true);
            grey.setOnClickListener(v -> mark("late-grey-tapped"));
            f.addView(grey);
            grey.postDelayed(() -> grey.addView(button("关闭", () -> {
                mark("late-ad-closed");
                f.removeView(grey);
            }), new android.widget.FrameLayout.LayoutParams(dp(300), dp(120), android.view.Gravity.CENTER)), 5000);
            setContentView(f);
        }, 12000);
    }

    /** Text that only a picture shows, as in a mini program. */
    private View plain(String text, int bg, int fg, int sp, Runnable onClick) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(sp);
        v.setTextColor(fg);
        v.setBackgroundColor(bg);
        v.setGravity(android.view.Gravity.CENTER);
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        if (onClick != null) v.setOnClickListener(x -> onClick.run());
        return v;
    }

    private static final String[] TASKS = {"今日到访村口", "今日进行3次点赞", "今日查看金币助手", "今日查看活动日历",
            "今日查看壁纸站", "今日查看忍者站"};
    private final int[] state = {0, 0, 0, 0, 0, 0};          // 0 去完成, 1 领取, 2 已领取
    private String stationTab = "首页";

    /** 福利站 (12-25): tabs, a list sorted 领取 / 去完成 / 已领取 that is refreshed 0.8 s late, one task that opens a tab. */
    private void station() { drawStation(); }

    private void openTab(String t) {
        mark("tab-" + new String[]{"home", "scroll", "village", "station"}[java.util.Arrays.asList("首页", "卷轴", "村口", "福利站").indexOf(t)]);
        if (t.equals("村口") && state[0] == 0) state[0] = 1;
        stationTab = t;
        drawStation();
    }

    private void drawStation() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackgroundColor(Color.WHITE);
        l.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        int w = ViewGroup.LayoutParams.MATCH_PARENT;
        l.addView(plain(stationTab.equals("福利站") ? "福利站" : "情报社", Color.WHITE, Color.BLACK, 20, null),
                new LinearLayout.LayoutParams(w, dp(56)));
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        l.addView(body, new LinearLayout.LayoutParams(w, 0, 1));
        if (stationTab.equals("福利站")) {
            for (int want : new int[]{1, 0, 2}) {
                for (int i = 0; i < TASKS.length; i++) {
                    if (state[i] != want) continue;
                    final int n = i;
                    LinearLayout r = new LinearLayout(this);
                    r.addView(plain(TASKS[i], Color.WHITE, Color.BLACK, 20, null), new LinearLayout.LayoutParams(0, dp(56), 1));
                    r.addView(plain(want == 1 ? "领取" : want == 0 ? "去完成" : "已领取",
                            want == 1 ? 0xff2e7d32 : want == 0 ? 0xffc62828 : 0xff9e9e9e, Color.WHITE, 18, () -> stationButton(n, want)),
                            new LinearLayout.LayoutParams(dp(120), dp(44)));
                    body.addView(r, new LinearLayout.LayoutParams(w, dp(64)));
                }
            }
        } else {
            body.addView(plain(stationTab + "的内容", 0xff37474f, Color.WHITE, 30, null), new LinearLayout.LayoutParams(w, dp(300)));
        }
        LinearLayout tabs = new LinearLayout(this);
        for (String t : new String[]{"首页", "卷轴", "村口", "福利站"}) {
            tabs.addView(plain(t, Color.WHITE, 0xff444444, 18, () -> openTab(t)), new LinearLayout.LayoutParams(0, dp(56), 1));
        }
        l.addView(tabs, new LinearLayout.LayoutParams(w, dp(56)));
        setContentView(l);
    }

    private void stationButton(int n, int shown) {
        if (shown == 1) {
            mark("st-claim" + n);
            state[n] = 2;
            getWindow().getDecorView().postDelayed(this::drawStation, 800);
        } else if (shown == 0) {
            mark("st-open" + n);
            if (n == 1) return;                      // 点赞: must never be tapped
            state[n] = 1;
            if (n == 5) openTab("首页");
            else getWindow().getDecorView().postDelayed(() -> startActivity(new Intent(this, MockActivity.class)
                    .putExtra("page", "sub")), n == 3 ? 3200 : 0);          // one opens after the app gave up on it
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if ("station".equals(getIntent().getStringExtra("page"))) drawStation();
    }

    /** A page that is still white when it is left again. */
    private void sub() {
        LinearLayout l = column();
        l.setBackgroundColor(Color.WHITE);
        setContentView(l);
        l.postDelayed(() -> {
            if (isFinishing() || isDestroyed()) return;
            mark("sub-loaded");
            l.addView(label("终于加载出来的页面"));
        }, 6000);
    }

    /** 掌上道聚城 (12-25): a spinner without text for 6 s, then 确认角色 whose 领取 only works after 2 s. */
    private void role() {
        android.widget.FrameLayout f = new android.widget.FrameLayout(this);
        LinearLayout p = column();
        for (String t : new String[]{"火影忍者手游", "福利礼包", "聚豆礼包", "7日签到礼包", "2个免费礼包可"}) p.addView(label(t));
        p.addView(button("一键领取", () -> {
            mark("role-oneclick");
            f.postDelayed(() -> {
                LinearLayout box = column();
                box.setClickable(true);
                box.setGravity(android.view.Gravity.BOTTOM);
                box.addView(label("确认角色"));
                boolean[] ready = {false};
                box.postDelayed(() -> ready[0] = true, 2000);
                Button ok = button("领取", () -> {
                    mark(ready[0] ? "role-claimed" : "role-grey");
                    if (ready[0]) f.removeView(box);
                });
                box.addView(ok);
                f.addView(box);
            }, 6000);
        }));
        f.addView(p);
        setContentView(f);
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
        l.addView(button("看广告页", () -> startActivity(new Intent(this, MockActivity.class).putExtra("page", "ads"))));
        l.addView(button("看引导页", () -> startActivity(new Intent(this, MockActivity.class).putExtra("page", "guide"))));
        LinearLayout pages = new LinearLayout(this);
        String[][] more = {{"看慢首页", "late"}, {"看福利站", "station"}, {"看掌聚", "role"}};
        for (String[] m : more) {
            pages.addView(button(m[0], () -> startActivity(new Intent(this, MockActivity.class).putExtra("page", m[1]))));
        }
        l.addView(pages);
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
