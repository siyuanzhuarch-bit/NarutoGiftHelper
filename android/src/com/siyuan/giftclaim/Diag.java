package com.siyuan.giftclaim;

import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Automatic evidence: whenever a step fails or something looks off, the screen text and a
 * screenshot are saved for that run, with no button to press. They can be shared as one zip
 * or uploaded to the private GitHub repo.
 */
final class Diag {
    private Diag() {}

    static File root(Context c) { return new File(c.getFilesDir(), "diag"); }

    static File runDir(Context c, long runId) { return new File(root(c), String.valueOf(runId)); }

    /** Saves screen text (+ screenshot on Android 11+). Returns the file names written. */
    static String[] capture(GiftService s, Finder f, long runId, String tag, String why) {
        File dir = runDir(s, runId);
        dir.mkdirs();
        String base = tag.replaceAll("[^A-Za-z0-9_-]", "_");
        String txt = base + ".txt";
        try (OutputStream out = new FileOutputStream(new File(dir, txt))) {
            String body = "原因：" + why + "\n时间：" + Log.now() + "\n" + f.dump();
            out.write(body.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            Log.app(s, "保存屏幕文字失败：" + e);
        }
        Bitmap shot = s.screenshot();
        if (shot == null) return new String[]{txt};
        String jpg = base + ".jpg";
        try (OutputStream out = new FileOutputStream(new File(dir, jpg))) {
            Bitmap small = shot.getWidth() > 1400
                    ? Bitmap.createScaledBitmap(shot, 1400, Math.round(shot.getHeight() * 1400f / shot.getWidth()), true)
                    : shot;
            small.compress(Bitmap.CompressFormat.JPEG, 72, out);
        } catch (Exception e) {
            Log.app(s, "保存截图失败：" + e);
            return new String[]{txt};
        }
        return new String[]{txt, jpg};
    }

    /** Keeps the evidence of the newest 15 runs. */
    static void prune(Context c) {
        File[] dirs = root(c).listFiles();
        if (dirs == null || dirs.length <= 15) return;
        Arrays.sort(dirs, (a, b) -> b.getName().compareTo(a.getName()));
        for (int i = 15; i < dirs.length; i++) deleteTree(dirs[i]);
    }

    private static void deleteTree(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        f.delete();
    }

    /** One zip with the report, the evidence files and the app log. */
    static File zip(Context c, RunReport r) throws Exception {
        File dir = new File(c.getCacheDir(), "share");
        dir.mkdirs();
        File[] old = dir.listFiles();
        if (old != null) for (File o : old) o.delete();
        File zip = new File(dir, "火影礼包诊断-" + r.id + ".zip");
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(zip))) {
            put(z, "report.md", r.full(c).getBytes(StandardCharsets.UTF_8));
            put(z, "report.json", r.json().toString(2).getBytes(StandardCharsets.UTF_8));
            File[] files = runDir(c, r.id).listFiles();
            if (files != null) for (File f : files) putFile(z, "evidence/" + f.getName(), f);
            putFile(z, "app.log", Log.file(c));
            putFile(z, "rules-in-use.json", Rules.cacheFile(c).exists() ? Rules.cacheFile(c) : null);
        }
        return zip;
    }

    static Intent shareIntent(Context c, File zip) {
        Uri uri = Uri.parse("content://" + DiagProvider.AUTHORITY + "/" + Uri.encode(zip.getName()));
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("application/zip");
        send.putExtra(Intent.EXTRA_STREAM, uri);
        send.putExtra(Intent.EXTRA_SUBJECT, zip.getName());
        send.setClipData(ClipData.newRawUri(zip.getName(), uri));
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        return Intent.createChooser(send, "发送诊断包").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    }

    private static void put(ZipOutputStream z, String name, byte[] data) throws Exception {
        z.putNextEntry(new ZipEntry(name));
        z.write(data);
        z.closeEntry();
    }

    private static void putFile(ZipOutputStream z, String name, File f) throws Exception {
        if (f == null || !f.exists()) return;
        z.putNextEntry(new ZipEntry(name));
        try (InputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) z.write(buf, 0, n);
        }
        z.closeEntry();
    }
}
