package com.siyuan.giftclaim;

import android.app.Activity;
import android.os.Bundle;

/** Target of the desktop shortcut 「一键领取」: starts a run and closes at once. */
public class StartActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        String only = getIntent().getStringExtra("only");
        if (only != null && !only.isEmpty()) {
            // one platform by id (used by the emulator test; harmless: it runs the user's own rules)
            Launch.start(this, java.util.Collections.singletonList(only), "单个平台");
        } else {
            Launch.quick(this, "桌面快捷方式");
        }
        finish();
    }
}
