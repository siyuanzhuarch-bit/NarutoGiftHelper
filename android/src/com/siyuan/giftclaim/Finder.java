package com.siyuan.giftclaim;

import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import android.graphics.Bitmap;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Reads the text on screen from every app window (popups first, our own strip excluded)
 * and matches it against a target: plain text (contains), exact text, or "re:" regex.
 * When an app does not expose its text (心悦俱乐部 and 掌上道聚城 home pages, ad popups), the
 * screenshot is read with OCR instead; those hits carry the package "ocr".
 */
final class Finder {
    /** One piece of text on screen and where it is. */
    static final class Hit {
        final String label;
        final Rect r;
        final String pkg;

        Hit(String label, Rect r, String pkg) {
            this.label = label;
            this.r = r;
            this.pkg = pkg;
        }

        int cx() { return r.centerX(); }

        int cy() { return r.centerY(); }

        int h() { return Math.max(1, r.height()); }
    }

    /** What to look for. */
    static final class Spec {
        final String raw;
        final boolean exact;
        final Pattern regex;
        final float top;
        final float bottom;

        Spec(String raw, boolean exact, float top, float bottom) {
            this.raw = raw;
            this.exact = exact;
            this.regex = raw.startsWith("re:") ? Pattern.compile(raw.substring(3)) : null;
            this.top = top;
            this.bottom = bottom;
        }

        String show() { return regex != null ? raw.substring(3) : raw; }

        boolean matches(String label) {
            if (regex != null) return regex.matcher(label).find();
            String want = norm(raw);
            return exact ? label.equals(want) : label.contains(want);
        }
    }

    private final GiftService service;
    private final String self;

    Finder(GiftService service) {
        this.service = service;
        this.self = service.getPackageName();
    }

    static String norm(CharSequence s) {
        if (s == null) return "";
        return s.toString().replaceAll("[\\s\\u200b\\u00a0]+", "");
    }

    /** OCR text also loses the punctuation it tends to invent around words (「游戏礼包，」 → 游戏礼包). */
    static String ocrNorm(String s) {
        return norm(s).replaceAll("[，,。.、：:；;！!？?「」『』【】\\[\\]()（）<>《》\"'“”‘’…|>■□]+", "");
    }

    // ------------------------------------------------------------------ OCR fallback

    private static volatile Ocr ocr;
    private static volatile String ocrError;
    private List<Hit> ocrCache;
    private long ocrAt;
    private int ocrVersion = -1;
    long ocrMillis;

    /** Loads the OCR models once per process (about 13 MB, about a second). */
    static synchronized Ocr ocr(android.content.Context c) {
        if (ocr != null || ocrError != null) return ocr;
        try {
            byte[] det = asset(c, "ocr/det.onnx"), rec = asset(c, "ocr/rec.onnx");
            List<String> labels = Arrays.asList(new String(asset(c, "ocr/labels.txt"), StandardCharsets.UTF_8).split("\n", -1));
            if (!labels.isEmpty() && labels.get(labels.size() - 1).isEmpty()) labels = labels.subList(0, labels.size() - 1);
            ocr = new Ocr(det, rec, labels, Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors())));
            Log.app(c, "OCR 已加载（" + labels.size() + " 个字）");
        } catch (Throwable t) {
            ocrError = String.valueOf(t);
            Log.app(c, "OCR 加载失败，只用无障碍读字：" + t);
        }
        return ocr;
    }

    /** After a run: the models and their threads are not kept while the service only rests (about 100 MB). */
    static synchronized void release() {
        if (ocr != null) ocr.close();
        ocr = null;
    }

    private static byte[] asset(android.content.Context c, String name) throws Exception {
        try (InputStream in = c.getAssets().open(name)) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
            return b.toByteArray();
        }
    }

    /** Text read from a screenshot; cached until the next tap/swipe/back (or 1.5 s). Empty if unavailable. */
    List<Hit> ocrHits() { return ocrHits(1500); }

    void forgetPicture() { ocrCache = null; }

    /** The run is over: nothing of the screen is kept. */
    void dropAll() {
        ocrCache = null;
        picture = null;
    }

    /** When the last read picture was taken; reading it can take seconds. */
    private long shotAt;

    long shotAt() { return shotAt; }

    private int[] picture;
    private int pictureW, pictureH;

    /** The × of a popup, or the visible part of a cut-off close ring; null when there is none. */
    int[] closeMark() {
        if (picture == null) return null;
        int[] x = CloseX.find(picture, pictureW, pictureH);
        return x != null ? x : CloseRing.find(picture, pictureW, pictureH);
    }

    /**
     * Whether something lies over the page: the foot of the page is shaded. Measured on 40 pictures of the four
     * apps (12-23 to 12-28): 77-127 of 255 under an ad, a dialog or a loading layer, 185-255 on an open page.
     */
    boolean covered() {
        return picture != null && (bright(0.32f, 0.93f, 0.68f, 0.985f, 150) < 0.2f || bright(0.32f, 0.86f, 0.68f, 0.92f, 150) < 0.2f);
    }

    /**
     * Covered with nothing bright on the layer: the page is loading, or a popup has not shown its picture yet.
     * Only the middle counts, a phone app on a landscape tablet has bright edges beside it (掌上道聚城 12-28).
     */
    boolean dimmed() { return covered() && bright(0.32f, 0.07f, 0.68f, 0.93f, 150) < 0.02f; }

    /** Share of the area (in parts of the screen) at least this bright. */
    private float bright(float x0, float y0, float x1, float y1, int least) {
        Rect strip = service.overlay == null ? null : service.overlay.rect();
        int n = 0, k = 0;
        for (int y = (int) (pictureH * y0); y < pictureH * y1; y += 6) {
            for (int x = (int) (pictureW * x0); x < pictureW * x1; x += 6) {
                if (strip != null && strip.contains(x, y)) continue;
                int c = picture[y * pictureW + x];
                n++;
                if (((c >> 16 & 255) * 3 + (c >> 8 & 255) * 6 + (c & 255)) / 10 >= least) k++;
            }
        }
        return n == 0 ? 1 : k / (float) n;
    }

    /**
     * Whether the surroundings of this text are shaded, as the tab bar of a page is while a popup lies over it
     * (掌上道聚城 12-27: 69 of 255 under a picture ad, 255 without).
     */
    boolean shaded(Hit h) {
        if (picture == null) return false;
        int n = 0, bright = 0, m = h.h();
        for (int y = Math.max(0, h.r.top - m / 4); y < Math.min(pictureH, h.r.bottom + m / 4); y += 3) {
            for (int x = Math.max(0, h.r.left - m); x < Math.min(pictureW, h.r.right + m); x += 3) {
                int c = picture[y * pictureW + x];
                n++;
                if (((c >> 16 & 255) * 3 + (c >> 8 & 255) * 6 + (c & 255)) / 10 >= 170) bright++;
            }
        }
        return n > 0 && bright * 10 < n;
    }

    /**
     * Whether this text lies under a grey layer: nothing near it is bright, not even white letters on a button. Checked
     * on 22 real pictures with a popup or loading layer (12-23 to 12-29): no button of a popup counts as buried.
     */
    boolean buried(Hit h) {
        if (picture == null || !covered()) return false;
        int n = 0, bright = 0, m = h.h();
        for (int y = Math.max(0, h.r.top - m / 4); y < Math.min(pictureH, h.r.bottom + m / 4); y += 2) {
            for (int x = Math.max(0, h.r.left - m); x < Math.min(pictureW, h.r.right + m); x += 2) {
                int c = picture[y * pictureW + x];
                n++;
                if (((c >> 16 & 255) * 3 + (c >> 8 & 255) * 6 + (c & 255)) / 10 >= 150) bright++;
            }
        }
        return n > 0 && bright * 100 < n;
    }

    /** Takes a new picture without reading any text (0.1 s instead of a second). */
    void peek() {
        Bitmap shot = service.screenshot();
        if (shot == null) return;
        int w = shot.getWidth(), h = shot.getHeight();
        int[] px = new int[w * h];
        shot.getPixels(px, 0, w, 0, 0, w, h);
        shot.recycle();
        picture = px;
        pictureW = w;
        pictureH = h;
        ocrCache = null;                    // what was read belongs to the picture before
    }

    /**
     * Where the screen has something darker than its background, on a coarse grid: enough to tell whether a page
     * was left or came back without reading any text (a reading takes about a second, this 0.1 s).
     * Measured on 福利站 (12-25): same page 0.92, another page at most 0.37; the tab bar on another tab 0.75,
     * on a page without tab bar at most 0.08.
     */
    static final class Look {
        private final java.util.BitSet dark = new java.util.BitSet();
        private int height, cols;

        /** How much of the page itself is the same, 0..1. */
        double body(Look o) { return same(o, height * 12 / 100, height * 90 / 100); }

        /** The same for the row of tabs whose label is at y; the system's own bar below it is left out. */
        double tabs(Look o, int y) { return same(o, y - height * 6 / 100, y + height * 15 / 1000); }

        /** Whether the row of tabs at this height is dark all over: a grey layer lies on it, or it is another page. */
        boolean veiled(int y) {
            int n = 0, k = 0;
            for (int r = Math.max(0, y - height * 6 / 100) / 8; r <= (y + height * 15 / 1000) / 8; r++) {
                for (int x = cols * 32 / 100; x < cols * 68 / 100; x++, n++) if (dark.get(r * cols + x)) k++;
            }
            return n > 0 && k > n * 0.85;
        }

        /**
         * Whether the list row of this button still shows the same text at the same place (left of the button).
         * Measured on 福利站 (12-26): two different rows at most 0.55.
         */
        boolean row(Look o, Hit button) {
            int half = height * 28 / 1504, x1 = Math.max(0, (button.r.left - button.r.width() / 3) / 8), both = 0, any = 0;
            for (int y = (button.cy() - half) / 8; y <= (button.cy() + half) / 8; y++) {
                for (int x = 0; x < x1; x++) {
                    boolean a = dark.get(y * cols + x), b = o.dark.get(y * cols + x);
                    if (a && b) both++;
                    if (a || b) any++;
                }
            }
            return any > 0 && both >= any * 0.8;
        }

        private double same(Look o, int top, int bottom) {
            int from = Math.max(0, top / 8) * cols, to = Math.max(from, bottom / 8 * cols);
            java.util.BitSet a = dark.get(from, to), b = o.dark.get(from, to);
            java.util.BitSet both = (java.util.BitSet) a.clone();
            both.and(b);
            a.or(b);
            return a.isEmpty() ? 1 : both.cardinality() / (double) a.cardinality();
        }
    }

    /** A look at the screen now, or null when no screenshot can be taken. */
    Look look() {
        Bitmap shot = service.screenshot();
        if (shot == null) return null;
        Look l = look(shot, shot.getWidth(), shot.getHeight());
        shot.recycle();
        return l;
    }

    /** The look of the picture that was read last. */
    Look pictureLook() { return picture == null ? null : look(null, pictureW, pictureH); }

    private Look look(Bitmap shot, int w, int h) {
        Rect strip = service.overlay == null ? null : service.overlay.rect();
        Look l = new Look();
        int i = 0;
        l.height = h;
        l.cols = (w + 7) / 8;
        int[] row = new int[w];
        for (int y = 0; y < h; y += 8) {
            if (shot != null) shot.getPixels(row, 0, w, 0, y, w, 1);
            else System.arraycopy(picture, y * w, row, 0, w);
            for (int x = 0; x < w; x += 8, i++) {
                if (strip != null && strip.contains(x, y)) continue;
                int c = row[x];
                if (((c >> 16 & 255) * 3 + (c >> 8 & 255) * 6 + (c & 255)) / 10 < 225) l.dark.set(i);
            }
        }
        return l;
    }

    /** maxAge: how old (ms) an earlier reading may be, if nothing was tapped since. */
    List<Hit> ocrHits(long maxAge) {
        int v = service.actions;
        if (ocrCache != null && v == ocrVersion && System.currentTimeMillis() - ocrAt < maxAge) return ocrCache;
        List<Hit> out = new ArrayList<>();
        Ocr engine = ocr(service);
        if (engine == null) return out;
        long taken = System.currentTimeMillis();
        Bitmap shot = service.screenshot();
        if (shot == null) return out;
        shotAt = taken;
        try {
            long t0 = System.currentTimeMillis();
            int w = shot.getWidth(), h = shot.getHeight();
            int[] px = new int[w * h];
            shot.getPixels(px, 0, w, 0, 0, w, h);
            picture = px;
            pictureW = w;
            pictureH = h;
            android.graphics.Rect strip = service.overlay == null ? null : service.overlay.rect();
            for (Ocr.Text t : engine.read(px, w, h)) {
                Rect r = new Rect(t.x1, t.y1, t.x2, t.y2);
                if (strip != null && strip.contains(r.centerX(), r.centerY())) continue;   // our own 停止 strip
                String label = ocrNorm(t.label);
                if (!label.isEmpty()) out.add(new Hit(label, r, "ocr"));
            }
            ocrMillis = System.currentTimeMillis() - t0;
        } catch (Throwable t) {
            Log.app(service, "OCR 出错：" + t);
        }
        ocrCache = out;
        ocrAt = System.currentTimeMillis();
        ocrVersion = v;
        return out;
    }

    /** Accessibility first; if it has nothing for this target, the screenshot. */
    List<Hit> findAny(Spec spec) {
        List<Hit> hits = find(spec);
        return hits.isEmpty() ? filter(ocrHits(), spec) : hits;
    }

    /** Every visible piece of text, top window first. */
    List<Hit> all() {
        List<Hit> out = new ArrayList<>();
        Rect screen = service.screen();
        List<AccessibilityWindowInfo> windows = null;
        try {
            windows = service.getWindows();
        } catch (RuntimeException ignored) {
        }
        boolean any = false;
        if (windows != null) {
            for (AccessibilityWindowInfo w : windows) {
                if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                AccessibilityNodeInfo root = w.getRoot();
                if (root == null) continue;
                String pkg = String.valueOf(root.getPackageName());
                if (self.equals(pkg)) continue;
                any = true;
                walk(root, pkg, screen, out, 0);
            }
        }
        if (!any) {
            AccessibilityNodeInfo root = service.getRootInActiveWindow();
            if (root != null && !self.equals(String.valueOf(root.getPackageName()))) {
                walk(root, String.valueOf(root.getPackageName()), screen, out, 0);
            }
        }
        return out;
    }

    private void walk(AccessibilityNodeInfo n, String pkg, Rect screen, List<Hit> out, int depth) {
        if (n == null || depth > 80 || out.size() > 4000) return;
        Rect r = new Rect();
        n.getBoundsInScreen(r);
        if (n.isVisibleToUser() && r.width() > 0 && r.height() > 0 && Rect.intersects(r, screen)) {
            String t = norm(n.getText());
            String d = norm(n.getContentDescription());
            if (!t.isEmpty()) out.add(new Hit(t, r, pkg));
            if (!d.isEmpty() && !d.equals(t)) out.add(new Hit(d, r, pkg));
        }
        int count = n.getChildCount();
        for (int i = 0; i < count; i++) {
            AccessibilityNodeInfo child;
            try {
                child = n.getChild(i);
            } catch (RuntimeException e) {
                continue;
            }
            walk(child, pkg, screen, out, depth + 1);
        }
    }

    /** Packages of the app windows on screen, top first (our own strip excluded). */
    List<String> foreground() {
        List<String> out = new ArrayList<>();
        try {
            for (AccessibilityWindowInfo w : service.getWindows()) {
                if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                AccessibilityNodeInfo root = w.getRoot();
                if (root == null) continue;
                String pkg = String.valueOf(root.getPackageName());
                if (!self.equals(pkg) && !out.contains(pkg)) out.add(pkg);
            }
        } catch (RuntimeException ignored) {
        }
        if (out.isEmpty()) {
            // the window list can be empty for a moment while an app opens: use the active window
            AccessibilityNodeInfo root = service.getRootInActiveWindow();
            if (root != null && !self.equals(String.valueOf(root.getPackageName()))) out.add(String.valueOf(root.getPackageName()));
        }
        return out;
    }

    List<Hit> find(Spec spec) { return filter(all(), spec); }

    List<Hit> filter(List<Hit> hits, Spec spec) {
        Rect screen = service.screen();
        List<Hit> out = new ArrayList<>();
        for (Hit h : hits) {
            float y = (h.cy() - screen.top) / (float) Math.max(1, screen.height());
            if (y < spec.top || y > spec.bottom) continue;
            if (pageSized(h)) continue;
            if (spec.matches(h.label)) out.add(h);
        }
        return out;
    }

    /**
     * A short label on a box that covers much of the page: a container described by its button's text
     * (心悦俱乐部 12-23: 「一键领取」 was 1199x1331, so its centre was an empty spot far above the button).
     * Its place says nothing, so it is never matched; the picture then gives the real button.
     */
    boolean pageSized(Hit h) {
        Rect screen = service.screen();
        return !"ocr".equals(h.pkg) && h.label.length() <= 12
                && h.r.width() > screen.width() * 0.3f && h.r.height() > screen.height() * 0.3f;
    }

    /** Text dump for diagnostics: package names and each text with its position. */
    String dump() {
        List<Hit> hits = all();
        Rect s = service.screen();
        StringBuilder b = new StringBuilder();
        b.append("屏幕 ").append(s.width()).append('x').append(s.height()).append("，共 ").append(hits.size()).append(" 条文字\n");
        String pkg = null;
        int n = 0;
        for (Hit h : hits) {
            if (!h.pkg.equals(pkg)) {
                pkg = h.pkg;
                b.append("== ").append(pkg).append('\n');
            }
            b.append(h.label.length() > 40 ? h.label.substring(0, 40) + "…" : h.label)
                    .append("  @").append(h.cx()).append(',').append(h.cy())
                    .append(" (").append(h.r.width()).append('x').append(h.r.height()).append(")\n");
            if (++n >= 300) {
                b.append("……其余省略\n");
                break;
            }
        }
        List<Hit> o = ocrHits();
        b.append("== 截图识别（OCR）").append(o.size()).append(" 条，用时 ").append(ocrMillis).append(" ms\n");
        for (Hit h : o) {
            b.append(h.label.length() > 40 ? h.label.substring(0, 40) + "…" : h.label)
                    .append("  @").append(h.cx()).append(',').append(h.cy())
                    .append(" (").append(h.r.width()).append('x').append(h.r.height()).append(")\n");
        }
        return b.toString();
    }
}
