package com.siyuan.gifthome;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

/**
 * A desktop with four pages, like the one of the tablet (12-30): coming back from an app shows the page it was left on,
 * Home pressed on the desktop itself goes to the first page. The mini program's icon is in a folder on the third page;
 * the closed folder already shows the icon's name, a tap there only opens the folder. Once the icon was used the desktop
 * is left on the last page, so that the next search has to look for it.
 */
public final class HomeActivity extends Activity {
    private static int page = 2;
    private static boolean open;
    private boolean front;
    private float downX;

    private static void mark(String m) { Log.i("GiftMock", "MOCK home-" + m); }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        show();
    }

    @Override
    protected void onStart() {
        super.onStart();
        getWindow().getDecorView().postDelayed(() -> front = true, 300);
    }

    @Override
    protected void onStop() {
        super.onStop();
        front = false;
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if (!front) return;
        mark("main");
        page = 0;
        open = false;
        show();
    }

    @Override
    public void onBackPressed() {
        open = false;
        show();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        if (e.getAction() == MotionEvent.ACTION_DOWN) downX = e.getX();
        if (e.getAction() == MotionEvent.ACTION_UP && Math.abs(e.getX() - downX) > getWindow().getDecorView().getWidth() / 4f) {
            int to = Math.max(0, Math.min(3, page + (e.getX() < downX ? 1 : -1)));
            mark("swipe" + to);
            page = to;
            open = false;
            show();
            return true;
        }
        return super.dispatchTouchEvent(e);
    }

    private void text(FrameLayout f, String s, float x, float y, Runnable tap) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(16);
        t.setGravity(Gravity.CENTER);
        if (tap != null) t.setOnClickListener(v -> tap.run());
        f.addView(t, new FrameLayout.LayoutParams(-2, -2));
        View root = getWindow().getDecorView();
        root.post(() -> {
            t.setX(root.getWidth() * x);
            t.setY(root.getHeight() * y);
        });
    }

    private void show() {
        FrameLayout f = new FrameLayout(this);
        f.setBackgroundColor(0xffd8e4ee);
        if (open) {
            text(f, "火影忍者手游情报社", 0.24f, 0.44f, () -> {
                mark("icon");
                open = false;
                page = 3;
                show();
                startActivity(new Intent().setClassName("com.siyuan.giftmock", "com.siyuan.giftmock.MockActivity")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            });
        } else {
            text(f, "桌面第" + (page + 1) + "页", 0.45f, 0.1f, null);
            if (page == 2) {
                Runnable folder = () -> {
                    mark("folder");
                    open = true;
                    show();
                };
                text(f, "火影忍者手游情报社", 0.3f, 0.6f, folder);
                text(f, "文件夹", 0.32f, 0.66f, folder);
            }
        }
        setContentView(f);
    }
}
