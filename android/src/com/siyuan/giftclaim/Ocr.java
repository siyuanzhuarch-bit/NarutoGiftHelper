package com.siyuan.giftclaim;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;

import java.nio.FloatBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Reads text from a screenshot when an app does not expose it to accessibility (心悦俱乐部, 掌上道聚城
 * home pages, ad popups). PaddleOCR PP-OCRv3 Chinese detection + recognition (ONNX, from RapidOCR,
 * Apache-2.0) on ONNX Runtime 1.23.2 — the same runtime 替身计时器 uses on the tablet.
 * Screen text is horizontal, so boxes are axis-aligned rectangles (see tools/ocr/simple_ocr.py, the
 * Python reference this mirrors and is checked against). No Android classes: the same file runs in
 * the JVM check.
 */
final class Ocr implements AutoCloseable {
    /** One piece of text and its box in screen pixels. */
    static final class Text {
        final String label;
        final int x1, y1, x2, y2;
        final float score;

        Text(String label, int x1, int y1, int x2, int y2, float score) {
            this.label = label;
            this.x1 = x1;
            this.y1 = y1;
            this.x2 = x2;
            this.y2 = y2;
            this.score = score;
        }
    }

    static final int MAX_SIDE = 1280;
    private static final float THRESH = 0.3f, BOX_THRESH = 0.5f, UNCLIP = 1.6f, MIN_SCORE = 0.5f;
    private static final float[] MEAN = {0.406f, 0.456f, 0.485f};   // per R,G,B (model takes B,G,R order)
    private static final float[] STD = {0.225f, 0.224f, 0.229f};

    private final OrtEnvironment env;
    private final OrtSession det, rec;
    private final String detIn, recIn;
    private final String[] chars;

    Ocr(byte[] detModel, byte[] recModel, List<String> labels, int threads) throws Exception {
        env = OrtEnvironment.getEnvironment();
        OrtSession.SessionOptions o = new OrtSession.SessionOptions();
        o.setIntraOpNumThreads(threads);
        det = env.createSession(detModel, o);
        rec = env.createSession(recModel, o);
        detIn = det.getInputNames().iterator().next();
        recIn = rec.getInputNames().iterator().next();
        chars = new String[labels.size() + 2];
        chars[0] = "";                       // CTC blank
        for (int i = 0; i < labels.size(); i++) chars[i + 1] = labels.get(i);
        chars[chars.length - 1] = " ";
    }

    /** argb: w*h pixels (0xAARRGGBB). Returns the texts found, top to bottom. */
    List<Text> read(int[] argb, int w, int h) throws Exception {
        List<int[]> boxes = detect(argb, w, h);
        List<Text> out = new ArrayList<>();
        for (int[] b : boxes) {
            Text t = recognize(argb, w, b);
            if (t != null) out.add(t);
        }
        out.sort((a, b) -> a.y1 != b.y1 ? Integer.compare(a.y1, b.y1) : Integer.compare(a.x1, b.x1));
        return out;
    }

    // ------------------------------------------------------------------ detection

    private List<int[]> detect(int[] argb, int W, int H) throws Exception {
        float r = Math.min(1f, MAX_SIDE / (float) Math.max(W, H));
        int w = Math.max(32, Math.round(W * r / 32f) * 32);
        int h = Math.max(32, Math.round(H * r / 32f) * 32);
        float[][] rgb = resample(argb, W, 0, 0, W, H, w, h);   // [3][h*w] as R,G,B 0..255
        float[] input = new float[3 * w * h];
        // channel 0 = B, 1 = G, 2 = R
        for (int c = 0; c < 3; c++) {
            int src = 2 - c;
            float m = MEAN[src], s = STD[src];
            float[] plane = rgb[src];
            int off = c * w * h;
            for (int i = 0; i < w * h; i++) input[off + i] = (plane[i] / 255f - m) / s;
        }
        float[] prob;
        try (OnnxTensor t = OnnxTensor.createTensor(env, FloatBuffer.wrap(input), new long[]{1, 3, h, w});
             OrtSession.Result res = det.run(Collections.singletonMap(detIn, t))) {
            float[][][][] o = (float[][][][]) res.get(0).getValue();
            prob = new float[w * h];
            for (int y = 0; y < h; y++) System.arraycopy(o[0][0][y], 0, prob, y * w, w);
        }
        boolean[] bin = new boolean[w * h];
        for (int i = 0; i < bin.length; i++) bin[i] = prob[i] > THRESH;
        // 2x2 dilation
        boolean[] d = bin.clone();
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if (d[y * w + x]) continue;
                if ((y > 0 && bin[(y - 1) * w + x]) || (x > 0 && bin[y * w + x - 1])
                        || (y > 0 && x > 0 && bin[(y - 1) * w + x - 1])) d[y * w + x] = true;
            }
        }
        boolean[] seen = new boolean[w * h];
        List<int[]> boxes = new ArrayList<>();
        ArrayDeque<Integer> q = new ArrayDeque<>();
        float sx = W / (float) w, sy = H / (float) h;
        for (int start = 0; start < d.length; start++) {
            if (!d[start] || seen[start]) continue;
            seen[start] = true;
            q.add(start);
            int x1 = w, y1 = h, x2 = 0, y2 = 0;
            while (!q.isEmpty()) {
                int p = q.poll(), x = p % w, y = p / w;
                if (x < x1) x1 = x;
                if (x > x2) x2 = x;
                if (y < y1) y1 = y;
                if (y > y2) y2 = y;
                if (y + 1 < h) push(d, seen, q, p + w);
                if (y > 0) push(d, seen, q, p - w);
                if (x + 1 < w) push(d, seen, q, p + 1);
                if (x > 0) push(d, seen, q, p - 1);
            }
            x2++;
            y2++;
            int bw = x2 - x1, bh = y2 - y1;
            if (Math.min(bw, bh) < 3) continue;
            double sum = 0;
            for (int y = y1; y < y2; y++) for (int x = x1; x < x2; x++) sum += prob[y * w + x];
            if (sum / (bw * bh) < BOX_THRESH) continue;
            float dist = bw * bh * UNCLIP / (2f * (bw + bh));
            boxes.add(new int[]{
                    Math.max(0, (int) ((x1 - dist) * sx)), Math.max(0, (int) ((y1 - dist) * sy)),
                    Math.min(W, (int) ((x2 + dist) * sx)), Math.min(H, (int) ((y2 + dist) * sy))});
            if (boxes.size() >= 400) break;
        }
        return boxes;
    }

    private static void push(boolean[] d, boolean[] seen, ArrayDeque<Integer> q, int p) {
        if (d[p] && !seen[p]) {
            seen[p] = true;
            q.add(p);
        }
    }

    // ------------------------------------------------------------------ recognition

    private Text recognize(int[] argb, int W, int[] b) throws Exception {
        int cw = b[2] - b[0], ch = b[3] - b[1];
        if (cw < 4 || ch < 4) return null;
        int rw = Math.max(1, Math.min(48 * 40, (int) Math.ceil(48.0 * cw / ch)));
        float[][] rgb = resample(argb, W, b[0], b[1], cw, ch, rw, 48);
        float[] input = new float[3 * 48 * rw];
        for (int c = 0; c < 3; c++) {
            float[] plane = rgb[2 - c];   // B, G, R
            int off = c * 48 * rw;
            for (int i = 0; i < 48 * rw; i++) input[off + i] = (plane[i] / 255f - 0.5f) / 0.5f;
        }
        try (OnnxTensor t = OnnxTensor.createTensor(env, FloatBuffer.wrap(input), new long[]{1, 3, 48, rw});
             OrtSession.Result res = rec.run(Collections.singletonMap(recIn, t))) {
            float[][] o = ((float[][][]) res.get(0).getValue())[0];
            StringBuilder s = new StringBuilder();
            double sum = 0;
            int n = 0, last = -1;
            for (float[] step : o) {
                int best = 0;
                for (int k = 1; k < step.length; k++) if (step[k] > step[best]) best = k;
                if (best != 0 && best != last && best < chars.length) {
                    s.append(chars[best]);
                    sum += step[best];
                    n++;
                }
                last = best;
            }
            if (n == 0) return null;
            float score = (float) (sum / n);
            if (score < MIN_SCORE) return null;
            return new Text(s.toString(), b[0], b[1], b[2], b[3], score);
        }
    }

    // ------------------------------------------------------------------ resampling

    /**
     * Resizes the region (sx, sy, sw, sh) of an ARGB image to (dw, dh) with a triangle filter whose
     * support grows when shrinking (like PIL's BILINEAR, which the reference uses). Returns R, G, B planes.
     */
    static float[][] resample(int[] argb, int stride, int sx, int sy, int sw, int sh, int dw, int dh) {
        float[][] tmp = new float[3][dw * sh];
        Kernel kx = new Kernel(sw, dw);
        for (int y = 0; y < sh; y++) {
            int row = (sy + y) * stride + sx;
            for (int x = 0; x < dw; x++) {
                float r = 0, g = 0, bl = 0;
                for (int k = 0; k < kx.len[x]; k++) {
                    int p = argb[row + kx.start[x] + k];
                    float wgt = kx.w[x][k];
                    r += ((p >> 16) & 255) * wgt;
                    g += ((p >> 8) & 255) * wgt;
                    bl += (p & 255) * wgt;
                }
                tmp[0][y * dw + x] = r;
                tmp[1][y * dw + x] = g;
                tmp[2][y * dw + x] = bl;
            }
        }
        float[][] out = new float[3][dw * dh];
        Kernel ky = new Kernel(sh, dh);
        for (int y = 0; y < dh; y++) {
            for (int x = 0; x < dw; x++) {
                for (int c = 0; c < 3; c++) {
                    float v = 0;
                    for (int k = 0; k < ky.len[y]; k++) v += tmp[c][(ky.start[y] + k) * dw + x] * ky.w[y][k];
                    out[c][y * dw + x] = Math.max(0, Math.min(255, v));
                }
            }
        }
        return out;
    }

    private static final class Kernel {
        final int[] start, len;
        final float[][] w;

        Kernel(int in, int out) {
            start = new int[out];
            len = new int[out];
            w = new float[out][];
            double scale = in / (double) out;
            double filterScale = Math.max(1.0, scale);
            double support = filterScale;   // triangle support 1.0, widened when shrinking
            for (int i = 0; i < out; i++) {
                double center = (i + 0.5) * scale;
                int lo = Math.max(0, (int) (center - support + 0.5));
                int hi = Math.min(in, (int) (center + support + 0.5));
                if (hi <= lo) hi = Math.min(in, lo + 1);
                float[] ws = new float[hi - lo];
                double total = 0;
                for (int j = lo; j < hi; j++) {
                    double t = Math.abs((j - center + 0.5) / filterScale);
                    double v = t < 1 ? 1 - t : 0;
                    ws[j - lo] = (float) v;
                    total += v;
                }
                if (total <= 0) {
                    ws = new float[]{1f};
                    hi = lo + 1;
                } else {
                    for (int j = 0; j < ws.length; j++) ws[j] /= (float) total;
                }
                start[i] = lo;
                len[i] = hi - lo;
                w[i] = ws;
            }
        }
    }

    @Override
    public void close() {
        try {
            det.close();
            rec.close();
        } catch (Exception ignored) {
        }
    }
}
