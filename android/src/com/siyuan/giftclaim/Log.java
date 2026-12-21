package com.siyuan.giftclaim;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** A small rolling app log (files/app.log, about 200 KB) that goes into every diagnostics package. */
final class Log {
    private static final long MAX = 200_000;

    private Log() {}

    static String now() {
        return new SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA).format(new Date());
    }

    static synchronized void app(Context c, String line) {
        android.util.Log.i("GiftClaim", line);
        try {
            File f = new File(c.getFilesDir(), "app.log");
            if (f.length() > MAX) {
                File old = new File(c.getFilesDir(), "app.old.log");
                old.delete();
                f.renameTo(old);
            }
            try (FileOutputStream out = new FileOutputStream(f, true)) {
                out.write(("[" + now() + "] " + line + "\n").getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {
        }
    }

    static File file(Context c) { return new File(c.getFilesDir(), "app.log"); }
}
