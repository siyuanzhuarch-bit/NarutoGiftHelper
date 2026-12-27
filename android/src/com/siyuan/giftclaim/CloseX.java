package com.siyuan.giftclaim;

/**
 * Finds the × that closes an ad: two crossing strokes inside a thin circle (福利站 12-28: 1199,1330; 心悦 12-28:
 * 1697,437), on a round disc (确认角色), or standing alone on an even ground. It has no text, so neither
 * accessibility nor OCR sees it. Sizes count in 1/1504 of the screen height. No Android classes, so the same
 * file runs in the JVM check.
 */
final class CloseX {
    private static final int[] ARM = {8, 9, 10, 11, 12, 13, 14, 16, 18, 20, 23};
    private static final double[] AT = {0.3, 0.5, 0.7, 0.88};
    private static final double[] COS = new double[36], SIN = new double[36];

    static {
        for (int i = 0; i < 36; i++) {
            COS[i] = Math.cos(Math.PI * i / 18);
            SIN[i] = Math.sin(Math.PI * i / 18);
        }
    }

    private final int[] lum;
    private final int w, h;

    private CloseX(int[] argb, int w, int h) {
        this.w = w;
        this.h = h;
        lum = new int[w * h];
        for (int i = 0; i < lum.length; i++) {
            int c = argb[i];
            lum[i] = ((c >> 16 & 255) * 3 + (c >> 8 & 255) * 6 + (c & 255)) / 10;
        }
    }

    /** Where to tap, or null. Looked for below the title bar only: up there a × or ◎ closes the whole page. */
    static int[] find(int[] argb, int w, int h) { return new CloseX(argb, w, h).search(); }

    private int[] search() {
        double u = h / 1504.0, best = 0;
        int[] at = null;
        int step = Math.max(1, (int) Math.round(2 * u));
        for (int y = h / 10; y < h - 12 * u; y += step) {
            for (int x = (int) (30 * u); x < w - 30 * u; x += step) {
                for (int arm : ARM) {
                    double a = arm * u, s = cross(x, y, a);
                    if (s <= 0) continue;
                    s *= frame(x, y, a);
                    if (s > best) {
                        best = s;
                        at = new int[]{x, y};
                    }
                }
            }
        }
        return at;
    }

    private int l(double x, double y) {
        int xi = (int) (x + 0.5), yi = (int) (y + 0.5);
        return xi < 0 || yi < 0 || xi >= w || yi >= h ? -1 : lum[yi * w + xi];
    }

    /** Both diagonals differ from the four gaps between them, all the same way: the mean contrast, or 0. */
    private double cross(double x, double y, double a) {
        int c = l(x, y), sign = 0;
        // the quick test that nearly every place fails
        int up = l(x, y - a * 0.8), left = l(x - a * 0.8, y);
        if (up < 0 || left < 0) return 0;
        if (c - up >= 40 && c - left >= 40) sign = 1;
        else if (up - c >= 40 && left - c >= 40) sign = -1;
        else return 0;
        int good = 0, all = 0;
        double sum = 0;
        for (double t : AT) {
            double d = a * t, e = d * 1.3;
            int[] arm = {l(x - d, y - d), l(x + d, y - d), l(x - d, y + d), l(x + d, y + d)};
            int[] gap = {l(x, y - e), l(x + e, y), l(x, y + e), l(x - e, y)};
            for (int i = 0; i < 4; i++) {
                if (arm[i] < 0 || gap[i] < 0) return 0;
                all++;
                int least = Math.min(sign * (arm[i] - gap[i]), sign * (arm[i] - gap[(i + 1) % 4]));
                if (least >= 30) good++;
                sum += least;
            }
            if (all - good > 1) return 0;
        }
        return sum / all;
    }

    /** What is around the strokes: a circle line, the edge of a disc, or nothing at all; 0 for anything else. */
    private double frame(double x, double y, double a) {
        double u = h / 1504.0;
        int ground = (l(x, y - a * 1.1) + l(x, y + a * 1.1) + l(x - a * 1.1, y) + l(x + a * 1.1, y)) / 4;
        for (double r = a * 1.7; r <= a * 3.1; r += Math.max(1, u)) {
            int line = 0, edge = 0, sign = 0, seen = 0;
            for (int i = 0; i < 36; i++) {
                int in = l(x + COS[i] * (r - 5 * u), y + SIN[i] * (r - 5 * u)), out = l(x + COS[i] * (r + 5 * u), y + SIN[i] * (r + 5 * u)),
                        on = l(x + COS[i] * r, y + SIN[i] * r);
                if (in < 0 || out < 0 || on < 0) continue;
                seen++;
                if (Math.min(on - in, on - out) >= 25 || Math.min(in - on, out - on) >= 25) line++;
                if (Math.abs(in - out) >= 10 && Math.abs(in - ground) <= 14) {
                    edge++;
                    sign += in > out ? 1 : -1;
                }
            }
            if (seen >= 24 && (line >= seen * 0.78 || edge >= seen * 0.9 && Math.abs(sign) >= seen * 0.85)) return 2;
        }
        int clean = 0;
        for (int i = 0; i < 36; i++) {
            for (double r : new double[]{1.6, 2.0, 2.5}) {
                int v = l(x + COS[i] * a * r, y + SIN[i] * a * r);
                if (v >= 0 && Math.abs(v - ground) <= 12) clean++;
            }
        }
        return clean >= 106 ? 1 : 0;
    }
}
