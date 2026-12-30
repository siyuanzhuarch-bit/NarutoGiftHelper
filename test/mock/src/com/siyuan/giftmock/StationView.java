package com.siyuan.giftmock;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import java.util.ArrayList;
import java.util.List;

/**
 * 福利站 as measured on the tablet (12-23 to 12-26), drawn at its real places (2400x1504), nothing readable but the
 * picture. It misbehaves like the real one: the list is refreshed late after a claim or a visit and rows move under
 * the finger, a tap right after scrolling only stops the list, 金币助手 does not open from the list (Android 11+: the
 * second tap does; Android 14: never, only the icon on 首页), the sign-in window comes late, a tab tapped too soon is lost.
 * 立即签到 has no effect three times, then 选择区服角色 comes up with a × like an ad (12-31); "the user" answers it after 6 s.
 * An ad with a × lies over everything once (12-28): on 首页, or in the middle of the claims (Android 11). Back closes the
 * whole program then too.
 */
final class StationView extends View {
    /** The daily tasks start below the screen (12-28). */
    private static final int DOWN = 640;
    private static final int GO = 0, TAKE = 1, NOT = 2, TAKEN = 3;
    private static final String[] NAME = {"今日签到", "今日浏览1个帖子", "今日进行3次点赞", "今日到访村口", "今日查看金币助手",
            "今日查看卷轴战绩", "今日查看活动日历", "今日查看壁纸站", "今日查看忍者站", "今日访问1次他人主页", "今日决斗场胜利1次", "绑定手机号"};
    private static final int[] PLUS = {10, 10, 20, 20, 20, 20, 10, 10, 10, 10, 20, 50};
    private final int[] state = {GO, GO, GO, GO, GO, GO, GO, GO, GO, GO, NOT, TAKEN};
    private int[] shown = state.clone();        // what the list shows until it is refreshed
    private int score, scoreShown, coinTaps;
    private final List<Integer> opened = new ArrayList<>();
    private String page = "首页", back = "首页", dialog = "";
    private long tabAt, dragEnd, claimAt;
    private boolean expanded, signAsked, ad, adShown;
    private boolean bound;
    private int deadTaps;
    private float scroll, downX, downY, lastY;
    private boolean moved;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Activity activity;

    StationView(Activity a) {
        super(a);
        activity = a;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    private static void mark(String m) { Log.i("GiftMock", "MOCK " + m); }

    private float k() { return getHeight() / 1504f; }

    private float left() { return (getWidth() - 943 * k()) / 2 - 729 * k(); }

    private void refreshIn(long ms) {
        postDelayed(() -> {
            shown = state.clone();
            scoreShown = score;
            invalidate();
        }, ms);
    }

    private List<Integer> rows() {
        List<Integer> out = new ArrayList<>();
        for (int want : new int[]{TAKE, GO, NOT, TAKEN}) {
            for (int i = 0; i < shown.length; i++) if (shown[i] == want) out.add(i);
        }
        return expanded ? out : out.subList(0, 5);
    }

    private float limit() { return Math.max(0, DOWN + 978 + rows().size() * 109 + 1650 - 1388); }     // other offers follow below the list

    private final android.widget.OverScroller roll = new android.widget.OverScroller(getContext());
    private android.view.VelocityTracker speed;

    /** A page rolls on after a quick swipe, as the real one does (12-30: 活跃度 was thrown off the top). */
    @Override
    public void computeScroll() {
        if (!roll.computeScrollOffset()) return;
        scroll = Math.max(0, Math.min(limit(), roll.getCurrY()));
        postInvalidateOnAnimation();
    }

    // ---------------------------------------------------------------- drawing
    private void text(Canvas c, String s, float x, float y, float size, int color, boolean centre) {
        paint.setColor(color);
        paint.setTextSize(size);
        paint.setTextAlign(centre ? Paint.Align.CENTER : Paint.Align.LEFT);
        c.drawText(s, x, y + size * 0.36f, paint);
    }

    private void box(Canvas c, float x0, float y0, float x1, float y1, int color) {
        paint.setColor(color);
        c.drawRoundRect(new RectF(x0, y0, x1, y1), 10, 10, paint);
    }

    @Override
    protected void onDraw(Canvas c) {
        c.drawColor(0xfff7f7f7);
        c.save();
        c.translate(left(), 0);
        c.scale(k(), k());
        box(c, 729, 0, 1672, 1504, 0xffffffff);
        switch (page) {
            case "福利站": station(c); break;
            case "首页": home(c); break;
            case "帖子": text(c, "一篇帖子的正文", 1200, 400, 40, 0xff222222, true); break;
            case "sub": break;                                    // still white when it is left again
            default: box(c, 760, 200, 1640, 900, 0xff37474f);
        }
        if (!"sub".equals(page) && !"帖子".equals(page)) {
            box(c, 729, 1388, 1672, 1504, 0xffffffff);
            String[] t = {"首页", "卷轴", "村口", "福利站", "我的"};
            for (int i = 0; i < 5; i++) {
                int col = t[i].equals(page) ? 0xff333333 : 0xff999999;
                box(c, 805 + i * 188, 1408, 845 + i * 188, 1452, col);
                text(c, t[i], 825 + i * 188, 1481, 25, col, true);
            }
        }
        if (!dialog.isEmpty()) {
            box(c, 729, 146, 1672, 1388, 0xa0000000);       // the tab bar and the title stay bright, as on the tablet
            box(c, 850, 500, 1550, dialog.equals("role") ? 1160 : 1220, 0xffffffff);
            if (dialog.equals("role")) {
                text(c, "选择区服角色", 1200, 560, 44, 0xffc9413a, true);
                text(c, "QQ安卓鸿蒙2739区咒符引爆", 1200, 700, 34, 0xff333333, true);
                button(c, "选择其他区服", 1038, 1093);
                button(c, "立即绑定", 1360, 1093);
                paint.setColor(0xffffffff);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(4);
                c.drawCircle(1200, 1224, 38, paint);
                c.drawLine(1188, 1212, 1212, 1236, paint);
                c.drawLine(1212, 1212, 1188, 1236, paint);
                paint.setStyle(Paint.Style.FILL);
            }
            if (dialog.equals("sign")) button(c, "立即签到", 1200, 1138);
            else if (dialog.startsWith("ask")) {
                text(c, "温馨提示", 1200, 600, 44, 0xff222222, true);
                button(c, "取消", 1040, 873);
                button(c, "确认", 1360, 873);
            } else if (dialog.startsWith("got")) button(c, "我知道了", 1200, 988);
        }
        if (ad) {
            box(c, -3000, 0, 6000, 1504, 0x99000000);
            box(c, 780, 257, 1620, 1237, 0xffa02020);
            text(c, "跑起来吧鸣人", 1200, 836, 110, 0xfffff0c0, true);
            box(c, 1025, 1010, 1370, 1105, 0xffffd040);
            text(c, "立即前往", 1199, 1061, 48, 0xff5a2a00, true);
            paint.setColor(0xff15120c);
            c.drawCircle(1199, 1330, 38, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(5);
            paint.setColor(0xfffff0c8);
            c.drawCircle(1199, 1330, 37, paint);
            c.drawLine(1183, 1314, 1215, 1346, paint);
            c.drawLine(1215, 1314, 1183, 1346, paint);
            paint.setStyle(Paint.Style.FILL);
        }
        c.restore();
    }

    private void showAd() {
        if (adShown) return;
        adShown = ad = true;
        mark("st-ad-shown");
        invalidate();
    }

    private void button(Canvas c, String s, float x, float y) {
        box(c, x - 110, y - 38, x + 110, y + 38, 0xffc9413a);
        text(c, s, x, y, 38, 0xffffffff, true);
    }

    private void station(Canvas c) {
        c.save();
        c.clipRect(729, 146, 1672, 1388);
        c.translate(0, -scroll);
        text(c, "每日签到", 849, 301, 32, 0xff222222, true);
        if (shown[0] == GO) button(c, "一键签到", 1200, 524);
        else text(c, "今日已签", 1200, 524, 36, 0xff777777, true);
        text(c, "活跃任务", 875, DOWN + 688, 42, 0xff111111, true);
        text(c, "活跃度", 837, DOWN + 778, 33, 0xff222222, true);
        text(c, "" + scoreShown, 837, DOWN + 822, 31, 0xffc9413a, true);
        int[] cx = {1131, 1368, 1546}, need = {40, 60, 100};
        for (int i = 0; i < 3; i++) {
            box(c, cx[i] - 55, DOWN + 742, cx[i] + 55, DOWN + 852, opened.contains(need[i]) ? 0xff9e9e9e : 0xff5d4037);
            text(c, "" + need[i], cx[i], DOWN + 885, 32, 0xff111111, true);
        }
        float y = DOWN + 978;
        for (int i : rows()) {
            box(c, 763, y - 45, 1638, y + 45, 0xfff8f7f5);
            text(c, NAME[i], 785, y, 35, 0xff222222, false);
            paint.setTextSize(35);
            text(c, "+" + PLUS[i], 785 + paint.measureText(NAME[i]) + 60, y, 28, 0xff888888, true);
            String[] b = {"去完成", "领取", "未完成", "已领取"};
            int[] col = {0xffc9413a, 0xff3f9e5a, 0xffc9413a, 0xffc0c0c0};
            box(c, 1478, y - 30, 1617, y + 30, col[shown[i]]);
            text(c, b[shown[i]], 1547, y, 32, 0xffffffff, true);
            y += 109;
        }
        text(c, expanded ? "收起任务" : "展开任务", 1200, y + 40, 32, 0xff888888, true);
        c.restore();
        box(c, 729, 0, 1672, 145, 0xfff7f7f7);
        text(c, "福利站", 1200, 98, 34, 0xff111111, true);
    }

    private void home(Canvas c) {
        String[] icons = {"忍者站", "活动日历", "壁纸站", "金币助手"};
        for (int i = 0; i < 4; i++) {
            box(c, 850 + i * 200, 480, 940 + i * 200, 560, 0xff8d6e63);
            text(c, icons[i], 895 + i * 200, 598, 28, 0xff222222, true);
        }
        text(c, "关注", 790, 702, 34, 0xff888888, true);
        text(c, "推荐", 941, 702, 36, 0xff111111, true);
        text(c, "攻略", 1087, 702, 34, 0xff888888, true);
        for (int i = 0; i < 3; i++) {
            text(c, "【活动】第" + (i + 1) + "篇帖子的标题", 780, 800 + i * 200, 34, 0xff222222, false);
            box(c, 1400, 750 + i * 200, 1620, 900 + i * 200, 0xff90a4ae);
        }
    }

    // ---------------------------------------------------------------- touching
    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float x = (e.getX() - left()) / k(), y = e.getY() / k();
        if (e.getAction() == MotionEvent.ACTION_DOWN) speed = android.view.VelocityTracker.obtain();
        if (speed != null) speed.addMovement(e);
        switch (e.getAction()) {
            case MotionEvent.ACTION_DOWN:
                roll.forceFinished(true);
                downX = x;
                downY = lastY = y;
                moved = false;
                break;
            case MotionEvent.ACTION_MOVE:
                if (Math.abs(y - downY) > 20) moved = true;
                if (moved && page.equals("福利站") && dialog.isEmpty()) {
                    scroll = Math.max(0, Math.min(limit(), scroll + lastY - y));
                    invalidate();
                }
                lastY = y;
                break;
            case MotionEvent.ACTION_UP:
                if (moved) {
                    dragEnd = SystemClock.uptimeMillis();
                    mark("st-drag");
                    speed.computeCurrentVelocity(1000);
                    int v = (int) (-speed.getYVelocity() / k());
                    if (Math.abs(v) > 150 && page.equals("福利站") && dialog.isEmpty()) {
                        mark("st-fling");
                        roll.fling(0, (int) scroll, 0, v, 0, 0, 0, (int) limit());
                        postInvalidateOnAnimation();
                    }
                }
                else if (SystemClock.uptimeMillis() - dragEnd > 400) tap(x, y);
                break;
            default:
        }
        return true;
    }

    private static boolean near(float x, float y, float bx, float by, float w, float h) {
        return Math.abs(x - bx) < w && Math.abs(y - by) < h;
    }

    private void tap(float x, float y) {
        invalidate();
        if (ad) {
            if (near(x, y, 1199, 1330, 42, 42)) {
                ad = false;
                mark("st-ad-closed");
            } else if (near(x, y, 1200, 747, 420, 490)) mark("st-ad-clicked");
            return;
        }
        if (!dialog.isEmpty()) {
            dialogTap(x, y);
            return;
        }
        if (page.equals("sub") || page.equals("帖子")) return;
        if (y > 1388) {
            int i = Math.round((x - 825) / 188);
            if (i < 0 || i > 4) return;
            if (SystemClock.uptimeMillis() - tabAt < 700) return;          // the page before is still opening
            tab(new String[]{"首页", "卷轴", "村口", "福利站", "我的"}[i]);
            return;
        }
        if (page.equals("首页")) {
            if (near(x, y, 1495, 560, 90, 100)) open("金币助手", 4);
            else if (y > 750) {
                page = back = "帖子";
                back = "首页";
                visited(1);
                mark("st-post");
            }
            return;
        }
        if (!page.equals("福利站")) return;
        y += scroll;
        if (state[0] == GO && near(x, y, 1200, 524, 110, 38)) dialog = "sign";
        int[] cx = {1131, 1368, 1546}, need = {40, 60, 100};
        for (int i = 0; i < 3; i++) {
            if (near(x, y, cx[i], DOWN + 797, 55, 55) && score >= need[i] && !opened.contains(need[i])) {
                dialog = (need[i] == 60 ? "got" : "ask") + need[i];
            }
        }
        List<Integer> rows = rows();
        int n = Math.round((y - DOWN - 978) / 109);
        if (n == rows.size() && near(x, y, 1200, DOWN + 978 + n * 109 + 40, 120, 40)) {
            expanded = !expanded;
            mark(expanded ? "st-expand" : "st-collapse");
        }
        if (n < 0 || n >= rows.size() || !near(x, y, 1547, DOWN + 978 + n * 109, 70, 30)) return;
        int i = rows.get(n);
        if (shown[i] == TAKE) {
            mark("st-claim" + i);
            if (state[i] != TAKE || SystemClock.uptimeMillis() - claimAt < 300) return;
            claimAt = SystemClock.uptimeMillis();
            state[i] = TAKEN;
            score += PLUS[i];
            refreshIn(1800);
            if (android.os.Build.VERSION.SDK_INT < 34 && score >= 50) postDelayed(this::showAd, 700);
        } else if (shown[i] == GO) {
            mark("st-open" + i);
            if (i == 4) {
                if (++coinTaps < 2 || android.os.Build.VERSION.SDK_INT >= 34) return;
                open(NAME[i], i);
            } else if (i == 3 || i == 5) {
                tab(i == 3 ? "村口" : "卷轴");
            } else if (i == 6 || i == 7) {
                open(NAME[i], i);
            } else {
                if (i == 8) visited(8);
                else mark("st-wrong" + i);         // 帖子, 点赞, 他人主页: nobody asked for these
                tab("首页");
            }
        }
    }

    private void visited(int i) { if (state[i] == GO) state[i] = TAKE; }

    private void open(String what, int i) {
        back = page;
        page = "sub";
        visited(i);
    }

    private void tab(String t) {
        tabAt = SystemClock.uptimeMillis();
        page = t;
        if (t.equals("首页")) postDelayed(this::showAd, 1200);
        if (t.equals("村口")) visited(3);
        if (t.equals("卷轴")) visited(5);
        if (t.equals("福利站")) arrived();
    }

    private void arrived() {
        refreshIn(900);
        if (!signAsked && state[0] == GO) {
            signAsked = true;
            postDelayed(() -> {
                if (page.equals("福利站") && state[0] == GO) dialog = "sign";
                invalidate();
            }, 2000);
        }
    }

    private void dialogTap(float x, float y) {
        String d = dialog;
        if (d.equals("role")) {
            mark(near(x, y, 1200, 1224, 42, 42) ? "st-role-closed" : "st-role-tapped");
            return;
        }
        if (d.equals("sign") && near(x, y, 1200, 1138, 110, 38) && !bound) {
            mark("st-sign-dead");
            if (++deadTaps < 4) return;
            dialog = "role";
            postDelayed(() -> {
                mark("st-role-user");
                bound = true;
                dialog = "sign";
                invalidate();
            }, 6000);
        } else if (d.equals("sign") && near(x, y, 1200, 1138, 110, 38)) {
            state[0] = TAKE;
            dialog = "wait";
            later("got0", 1500);
            refreshIn(1000);
        } else if (d.startsWith("ask") && near(x, y, 1360, 873, 110, 38)) {
            dialog = "wait";
            later("got" + d.substring(3), 2500);
        } else if (d.startsWith("got") && near(x, y, 1200, 988, 110, 38)) {
            dialog = "";
            if (!d.equals("got0")) {
                opened.add(Integer.parseInt(d.substring(3)));
                mark("st-chest" + d.substring(3) + "-score" + score);
            }
        }
    }

    private void later(String d, long ms) {
        postDelayed(() -> {
            dialog = d;
            invalidate();
        }, ms);
    }

    /** False when Back would close the mini program. */
    boolean back() {
        if (ad || !page.equals("sub") && !page.equals("帖子")) return false;
        page = back;
        if (page.equals("福利站")) arrived();
        invalidate();
        return true;
    }
}
