package com.siyuan.giftclaim;

/**
 * Finds the round close button (a thin bright ring on a dimmed page) that ad popups put in the middle
 * under the picture. It has no text, so neither accessibility nor OCR sees it. On a landscape tablet the
 * portrait popup is cut off and only the top of the ring shows at the bottom edge (掌上道聚城, 12-22):
 * a part of the ring is enough. No Android classes, so the same file runs in the JVM check.
 */
final class CloseRing {
    /** Where to tap, or null. */
    static int[] find(int[] argb, int w, int h) {
        double bestScore = 0;
        int[] best = null;
        final int n = 72;
        double[] cos = new double[n], sin = new double[n];
        for (int i = 0; i < n; i++) {
            cos[i] = Math.cos(2 * Math.PI * i / n);
            sin[i] = Math.sin(2 * Math.PI * i / n);
        }
        double step = h / 400.0;
        for (double cy = h * 0.5; cy <= h * 1.045; cy += step) {
            for (double r = h * 0.018; r <= h * 0.06; r += step) {
                if (cy - r > h * 0.985) continue;
                for (int k = -3; k <= 3; k++) {
                    double cx = w / 2.0 + k * step;
                    int seen = 0, ok = 0, run = 0;
                    double contrast = 0;
                    for (int i = 0; i < n; i++) {
                        double y = cy + sin[i] * r;
                        if (y >= h - 1 || cy + sin[i] * r * 1.22 >= h - 1) continue;
                        seen++;
                        int ring = 0;
                        for (int d = -1; d <= 1; d++) ring = Math.max(ring, lum(argb, w, h, cx + cos[i] * (r + d * step / 2), cy + sin[i] * (r + d * step / 2)));
                        int in = lum(argb, w, h, cx + cos[i] * r * 0.8, cy + sin[i] * r * 0.8);
                        int out = lum(argb, w, h, cx + cos[i] * r * 1.22, cy + sin[i] * r * 1.22);
                        int c = ring - Math.max(in, out);
                        if (c >= 55 && ring >= 150) {
                            ok++;
                            contrast += c;
                        }
                        if (seen >= 12 && ok < seen * 0.6) break;   // cannot become a ring any more
                    }
                    if (seen < n / 6 || ok < seen * 0.86) continue;
                    double score = ok * (contrast / ok) * (ok / (double) seen);
                    if (score > bestScore) {
                        bestScore = score;
                        double top = Math.max(0, cy - r), bottom = Math.min(h, cy + r);
                        best = new int[]{(int) Math.round(cx), (int) Math.round((top + bottom) / 2)};
                    }
                }
            }
        }
        return best;
    }

    private static int lum(int[] p, int w, int h, double x, double y) {
        int xi = (int) Math.round(x), yi = (int) Math.round(y);
        if (xi < 0 || yi < 0 || xi >= w || yi >= h) return 255;
        int c = p[yi * w + xi];
        return (((c >> 16) & 255) * 3 + ((c >> 8) & 255) * 6 + (c & 255)) / 10;
    }

    private CloseRing() {}
}
