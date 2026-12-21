package com.siyuan.giftclaim;

import android.app.Activity;
import android.os.Bundle;

/** Target of the desktop shortcut 「一键领取」: starts a run and closes at once. */
public class StartActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Launch.quick(this, "桌面快捷方式");
        finish();
    }
}
