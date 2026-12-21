package com.siyuan.giftclaim;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

final class Prefs {
    static final String LAST_DAY = "last_run_day";
    static final String TOKEN = "github_token";
    static final String DIAG_REPO = "diag_repo";
    static final String AUTO_UPLOAD = "auto_upload";
    static final String UPLOAD_PROBLEMS_ONLY = "upload_problems_only";
    static final String UPLOAD_PENDING = "upload_pending";
    static final String UPLOAD_LAST = "upload_last";
    static final String LAST_CHECK = "last_online_check";
    static final String UPDATE_TAG = "update_tag";
    static final String UPDATE_URL = "update_url";
    static final String UPDATE_PAGE = "update_page";
    static final String DEFAULT_DIAG_REPO = "siyuanzhuarch-bit/NarutoGiftHelper-diag";

    private Prefs() {}

    static SharedPreferences of(Context c) { return c.getSharedPreferences("gift", Context.MODE_PRIVATE); }

    static String today() { return new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(new Date()); }

    static boolean enabled(Context c, String platformId, boolean dflt) {
        return of(c).getBoolean("on_" + platformId, dflt);
    }

    static void setEnabled(Context c, String platformId, boolean on) {
        of(c).edit().putBoolean("on_" + platformId, on).apply();
    }
}
