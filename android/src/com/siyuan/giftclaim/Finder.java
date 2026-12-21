package com.siyuan.giftclaim;

import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Reads the text on screen from every app window (popups first, our own strip excluded)
 * and matches it against a target: plain text (contains), exact text, or "re:" regex.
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
            if (spec.matches(h.label)) out.add(h);
        }
        return out;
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
        return b.toString();
    }
}
