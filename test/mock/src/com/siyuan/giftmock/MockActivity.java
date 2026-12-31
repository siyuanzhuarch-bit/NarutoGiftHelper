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
        else if ("role".equals(page) || "lost".equals(page)) role("lost".equals(page));
        else if ("consent".equals(page) || "refuse".equals(page)) consent("consent".equals(page));
        else if ("games".equals(page) || "reset".equals(page) || "tapped".equals(page)) games(page);
        else if ("first".equals(page)) first();
        else if ("flaky".equals(page)) flaky();
        else if ("keys".equals(page)) setContentView(label("按键延迟测试"));
        else if ("cover".equals(page)) cover();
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

    /** tools/key-test.sh: when the kernel saw the key and when it got here; the volume then changes as usual. */
    @Override
    public boolean dispatchKeyEvent(android.view.KeyEvent e) {
        int c = e.getKeyCode();
        if (!"keys".equals(getIntent().getStringExtra("page"))
                || c != android.view.KeyEvent.KEYCODE_VOLUME_DOWN && c != android.view.KeyEvent.KEYCODE_VOLUME_UP) return super.dispatchKeyEvent(e);
        long late = android.os.SystemClock.uptimeMillis() - e.getEventTime();
        boolean done = super.dispatchKeyEvent(e);
        Log.i("GiftMock", "MOCKKEY " + (c == android.view.KeyEvent.KEYCODE_VOLUME_UP ? "up" : "down") + " action=" + e.getAction()
                + " repeat=" + e.getRepeatCount() + " late=" + late);
        return done;
    }

    @Override
    public void onBackPressed() {
        String page = getIntent().getStringExtra("page");
        if (("late".equals(page) || "cover".equals(page)) && greyLayer != null && greyLayer.getParent() != null) {
            mark(page + "-grey-back");
            ((ViewGroup) greyLayer.getParent()).removeView(greyLayer);
        } else if ("ads".equals(page) || "guide".equals(page) || "late".equals(page)) mark(page + "-back");   // Back does nothing here
        else {
            if (gameBack != null) {
                gameBack.run();
                return;
            }
            if (listId != null) {
                mark(listId + "refreshed");
                return;
            }
            if (station != null) {
                if (station.back()) return;
                mark("station-exit");       // the mini program would be closed
            }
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
            }), new android.widget.FrameLayout.LayoutParams(dp(300), dp(120), android.view.Gravity.CENTER)), 10000);    // a slow test machine needs 5 s for one look
            setContentView(f);
        }, 12000);
    }

    private StationView station;

    private void station() { setContentView(station = new StationView(this)); }

    /**
     * 掌上道聚城, 礼包中心 (12-25 to 12-28): 一键领取 puts a grey layer without any text over the page for 12 s; a tap on
     * it cancels. Then 确认角色 whose 领取 only works after 2 s, then the result. Variant: the first 一键领取 is lost.
     */
    private void role(boolean lost) {
        String id = lost ? "lost-" : "role-";
        android.widget.FrameLayout f = new android.widget.FrameLayout(this);
        LinearLayout p = column();
        for (String t : new String[]{"火影忍者手游", "福利礼包", "聚豆礼包"}) p.addView(label(t));
        LinearLayout row = new LinearLayout(this);
        TextView count = label("4个免费礼包可一键领取");
        row.addView(count);
        p.addView(row);
        p.addView(label("7日签到礼包"));
        p.addView(new View(this), new LinearLayout.LayoutParams(10, dp(260)));
        Button sign = button("签到", () -> mark(id + "sign"));
        int[] taps = {0};
        row.addView(button("一键领取", () -> {
            mark(id + "oneclick");
            if (lost && taps[0]++ == 0) return;
            View grey = new View(this);
            grey.setBackgroundColor(0x90000000);
            boolean[] off = {false};
            grey.setOnClickListener(v -> {
                mark(id + "cancelled");
                off[0] = true;
                f.removeView(grey);
            });
            f.addView(grey);
            f.postDelayed(() -> {
                if (off[0]) return;
                f.removeView(grey);
                LinearLayout box = column();
                box.setClickable(true);
                box.setGravity(android.view.Gravity.BOTTOM);
                box.addView(label("确认角色"));
                boolean[] ready = {false};
                box.postDelayed(() -> ready[0] = true, 2000);
                box.addView(button("领取", () -> {
                    mark(ready[0] ? id + "claimed" : id + "grey");
                    if (!ready[0]) return;
                    f.removeView(box);
                    LinearLayout busy = column();
                    busy.setClickable(true);
                    busy.addView(label("领取中"));
                    f.addView(busy);
                    f.postDelayed(() -> {
                        f.removeView(busy);
                        count.setText("1个免费礼包可一键领取");
                        sign.setText("已签到");
                        LinearLayout done = column();
                        done.setClickable(true);
                        done.addView(label("恭喜您领取了3个礼包"));
                        done.addView(button("确认", () -> {
                            mark(id + "confirmed");
                            f.removeView(done);
                        }));
                        done.addView(button("进入游戏", () -> mark(id + "game")));
                        f.addView(done);
                    }, 2500);
                }));
                f.addView(box);
            }, 12000);
        }));
        p.addView(sign);
        p.addView(label("高招S回流礼包"));
        p.addView(button("立即领取", () -> mark(id + "return")));
        f.addView(p);
        setContentView(f);
    }

    /**
     * 掌上道聚城 12-29: 一键领取 brings up 角色绑定授权. Only the user may press 确认授权: here the page does it by itself
     * after 9 s ("the user"), or never. A tap beside the window closes it, as on the tablet.
     */
    private void consent(boolean agrees) {
        String id = agrees ? "consent-" : "refuse-";
        android.widget.FrameLayout f = new android.widget.FrameLayout(this);
        LinearLayout p = column();
        for (String t : new String[]{"火影忍者手游", "福利礼包", "聚豆礼包"}) p.addView(label(t));
        LinearLayout row = new LinearLayout(this);
        TextView count = label("2个免费礼包可一键领取");
        row.addView(count);
        p.addView(row);
        p.addView(label("7日签到礼包"));
        row.addView(button("一键领取", () -> {
            mark(id + "oneclick");
            LinearLayout cover = new LinearLayout(this);
            cover.setOrientation(LinearLayout.VERTICAL);
            cover.setBackgroundColor(0x90000000);
            cover.setOnClickListener(v -> {
                mark(id + "closed");
                f.removeView(cover);
            });
            cover.addView(new View(this), new LinearLayout.LayoutParams(10, 0, 1));
            LinearLayout sheet = column();
            sheet.setClickable(true);
            for (String t : new String[]{"角色绑定授权", "掌上道聚城申请使用", "您的游戏角色、道具信息", "7日内不再提醒"}) sheet.addView(label(t));
            sheet.addView(button("确认授权", () -> mark(id + "tapped-by-helper")));
            cover.addView(sheet);
            f.postDelayed(() -> f.addView(cover), 900);
            if (!agrees) return;
            f.postDelayed(() -> {
                if (cover.getParent() == null) return;
                mark(id + "user");
                f.removeView(cover);
                View grey = new View(this);
                grey.setBackgroundColor(0x90000000);
                grey.setOnClickListener(v -> mark(id + "grey"));
                f.addView(grey);
                f.postDelayed(() -> {
                    f.removeView(grey);
                    count.setText("1个免费礼包可一键领取");
                    LinearLayout done = column();
                    done.setClickable(true);
                    done.addView(label("恭喜您领取了1个礼包"));
                    done.addView(button("确认", () -> {
                        mark(id + "confirmed");
                        f.removeView(done);
                    }));
                    f.addView(done);
                }, 5000);
            }, 10000);
        }));
        f.addView(p);
        setContentView(f);
    }

    /**
     * QQ浏览器 12-29, channel 游戏: right after 火影忍者 is chosen the page goes back to the first game, with an ad on top
     * (or without one). 去领取 of the wrong game asks for that game's data; Back closes the question, then the page.
     */
    private Runnable gameBack;
    private String listId;

    private void games(String mode) {
        boolean withAd = mode.equals("games");
        // 12-31: 火影忍者 stands first and is chosen already; a tap on the chosen game opens its page, without 恭喜获得
        boolean naruto = mode.equals("first");
        boolean opens = naruto || mode.equals("tapped");
        String id = mode + "-";
        android.widget.FrameLayout f = new android.widget.FrameLayout(this);
        String[] chosen = {opens ? "火影忍者" : "异人之下"};
        boolean[] once = {opens};
        LinearLayout p = column();
        p.addView(new View(this), new LinearLayout.LayoutParams(10, dp(130)));
        LinearLayout tabs = new LinearLayout(this);
        TextView act = label("活动·" + chosen[0]);
        p.addView(tabs);
        p.addView(act);
        for (String g : naruto ? new String[]{"火影忍者", "异人之下", "三角洲"} : new String[]{"异人之下", "火影忍者", "三角洲"}) {
            tabs.addView(button(g, () -> {
                if (opens && g.equals(chosen[0])) {
                    mark(id + "detail");
                    LinearLayout page = column();
                    page.setClickable(true);
                    page.addView(new View(this), new LinearLayout.LayoutParams(10, dp(200)));
                    for (String t : new String[]{"火影忍者", "正版火影忍者格斗手游", "攻略", "点击选择角色", "极速更新"}) page.addView(label(t));
                    f.addView(page);
                    p.setVisibility(View.INVISIBLE);
                    f.postDelayed(() -> f.addView(new Ad(id)), 700);
                    gameBack = () -> {
                        f.removeView(page);
                        p.setVisibility(View.VISIBLE);
                        gameBack = null;
                    };
                    return;
                }
                mark(id + (g.equals("火影忍者") ? "naruto" : "other"));
                chosen[0] = g;
                act.setText("活动·" + g);
                if (once[0]) return;
                once[0] = true;
                f.postDelayed(() -> {
                    chosen[0] = "异人之下";
                    act.setText("活动·异人之下");
                    if (withAd) f.addView(new Ad(id));
                }, 700);
            }));
        }
        LinearLayout row = new LinearLayout(this);
        row.addView(label("礼包·1个礼包未领取      "));
        row.addView(button("去领取", () -> {
            boolean right = chosen[0].equals("火影忍者");
            mark(id + (right ? "right" : "wrong"));
            LinearLayout page = column();
            page.setClickable(true);
            page.addView(label(chosen[0]));
            page.addView(label("福利"));
            page.addView(new View(this), new LinearLayout.LayoutParams(10, dp(200)));
            page.addView(label(right ? "恭喜获得" : "1个礼包未领取"));
            page.addView(label("QQ浏览器渠道用户认证"));
            f.addView(page);
            p.setVisibility(View.INVISIBLE);
            LinearLayout q = column();
            if (!right) {
                q.setClickable(true);
                q.addView(new View(this), new LinearLayout.LayoutParams(10, dp(300)));
                q.addView(label("QQ浏览器申请使用您的游戏数据"));
                q.addView(label(chosen[0]));
                q.addView(button("同意", () -> mark(id + "agreed")));
                q.addView(button("拒绝", () -> mark(id + "refused")));
                f.addView(q);
            }
            gameBack = () -> {
                if (q.getParent() != null) {
                    f.removeView(q);
                } else {
                    f.removeView(page);
                    p.setVisibility(View.VISIBLE);
                    gameBack = null;
                }
            };
        }));
        p.addView(row);
        // the texts of 01-01: 极速更新 stands on this list too, 去看看 does not; Back here only refreshes the list
        for (String t : new String[]{"去分享", "去抽奖", "极速更新"}) p.addView(label(t));
        p.addView(new View(this), new LinearLayout.LayoutParams(10, 0, 1));
        LinearLayout bar = new LinearLayout(this);
        for (String t : new String[]{"推荐", "小说", "首页", "多窗口"}) bar.addView(label(t));
        p.addView(bar);
        listId = id;
        f.addView(p);
        setContentView(f);
    }

    /** QQ浏览器 12-31: the home page with 将QQ浏览器设为默认浏览器 over it, a window of its own. */
    private void first() {
        LinearLayout p = column();
        LinearLayout tabs = new LinearLayout(this);
        for (String t : new String[]{"视频", "推荐", "游戏", "短剧"}) {
            tabs.addView(button(t, () -> {
                if (!t.equals("游戏")) return;
                mark("first-games");
                games("first");
            }));
        }
        p.addView(tabs);
        for (String t : new String[]{"新年戏曲晚会", "多地年宵花热销", "小说", "首页", "多窗口"}) p.addView(label(t));
        setContentView(p);
        LinearLayout q = column();
        q.addView(label("将QQ浏览器设为默认浏览器"));
        q.addView(label("网页极速安全浏览、文件万能查看编辑"));
        android.app.Dialog d = new android.app.Dialog(this);
        q.addView(button("设为默认", () -> mark("first-default")));
        q.addView(button("下次再说", () -> {
            mark("first-later");
            d.dismiss();
        }));
        d.setContentView(q);
        d.setOnCancelListener(x -> mark("first-cancel"));
        p.postDelayed(() -> { if (!isFinishing()) d.show(); }, 300);
    }

    /** A picture ad drawn like the one of QQ浏览器, 12-29: × in a circle under it. */
    private final class Ad extends View {
        private final android.graphics.Paint q = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final String id;

        Ad(String id) {
            super(MockActivity.this);
            this.id = id;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            mark(id + "ad-shown");
        }

        @Override
        protected void onDraw(android.graphics.Canvas c) {
            float k = getHeight() / 1504f, x = getWidth() / 2f, y = 1166 * k;
            c.drawColor(0xa8000000);
            q.setStyle(android.graphics.Paint.Style.FILL);
            q.setColor(0xff4a2a80);
            c.drawCircle(x, 620 * k, 280 * k, q);
            q.setColor(0xffe0204a);
            c.drawRect(x - 145 * k, 1003 * k, x + 145 * k, 1078 * k, q);
            q.setColor(Color.WHITE);
            q.setTextSize(44 * k);
            q.setTextAlign(android.graphics.Paint.Align.CENTER);
            c.drawText("立即前往", x, 1056 * k, q);
            q.setStyle(android.graphics.Paint.Style.STROKE);
            q.setStrokeWidth(4 * k);
            c.drawCircle(x, y, 36 * k, q);
            c.drawLine(x - 12 * k, y - 12 * k, x + 12 * k, y + 12 * k, q);
            c.drawLine(x + 12 * k, y - 12 * k, x - 12 * k, y + 12 * k, q);
        }

        @Override
        public boolean onTouchEvent(android.view.MotionEvent e) {
            if (e.getAction() == android.view.MotionEvent.ACTION_DOWN) {
                boolean in = Math.hypot(e.getX() - getWidth() / 2f, e.getY() - 1166 * getHeight() / 1504f) <= 40 * getHeight() / 1504f;
                mark(id + (in ? "ad-closed" : "ad-clicked"));
                if (in) ((ViewGroup) getParent()).removeView(this);
            }
            return true;
        }
    }

    private static int flakyRuns;

    /** Works only the second time it is opened. */
    private void flaky() {
        LinearLayout l = column();
        for (String t : new String[]{"不稳定的页面", "第一行", "第二行", "第三行", "第四行"}) l.addView(label(t));
        if (flakyRuns++ > 0) l.addView(label("这次加载出来了"));
        setContentView(l);
    }

    /** 掌上道聚城 12-27: a picture ad without words we know lies over the shaded page; only Back closes it. */
    private void cover() {
        android.widget.FrameLayout f = new android.widget.FrameLayout(this);
        LinearLayout p = column();
        p.addView(label("大图下的首页"));
        p.addView(new View(this), new LinearLayout.LayoutParams(10, 0, 1));
        p.addView(label("我的"));
        f.addView(p);
        greyLayer = new android.widget.FrameLayout(this);
        greyLayer.setBackgroundColor(0xb8000000);
        greyLayer.setClickable(true);
        View art = drawn("海量首发好礼放送", 0xffe0a040, () -> mark("cover-ad-opened"));
        ((ViewGroup) greyLayer).addView(art, new android.widget.FrameLayout.LayoutParams(dp(700), dp(400), android.view.Gravity.CENTER));
        f.addView(greyLayer);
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
        LinearLayout pages = new LinearLayout(this), pages2 = new LinearLayout(this);
        String[][] more = {{"看慢首页", "late"}, {"看福利站", "station"}, {"看掌聚", "role"}, {"看点丢", "lost"}, {"看大图", "cover"}, {"看不稳定", "flaky"},
                {"看绑定", "consent"}, {"看不绑定", "refuse"}, {"看游戏", "games"}, {"看重置", "reset"},
                {"看第一", "first"}, {"看误点", "tapped"}};
        for (String[] m : more) {
            (pages.getChildCount() < 6 ? pages : pages2).addView(button(m[0], () -> startActivity(new Intent(this, MockActivity.class).putExtra("page", m[1]))));
        }
        l.addView(pages);
        l.addView(pages2);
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
