package com.siyuan.giftclaim;

import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;

/**
 * Runs the app's own Ocr.java on the JVM over real tablet screenshots and checks that every
 * word the rules depend on is read (listed per image in test/ocr/expect.txt).
 *   java OcrCheck <models dir> <images dir> <expect.txt>
 */
public class OcrCheck {
    public static void main(String[] a) throws Exception {
        String models = a[0], images = a[1];
        List<String> labels = Files.readAllLines(Paths.get(models, "labels.txt"), StandardCharsets.UTF_8);
        int fails = 0;
        try (Ocr ocr = new Ocr(Files.readAllBytes(Paths.get(models, "det.onnx")),
                Files.readAllBytes(Paths.get(models, "rec.onnx")), labels, 4)) {
            for (String line : Files.readAllLines(Paths.get(a[2]), StandardCharsets.UTF_8)) {
                if (line.trim().isEmpty() || line.startsWith("#")) continue;
                String[] parts = line.split("\t");
                BufferedImage img = javax.imageio.ImageIO.read(new File(images, parts[0]));
                int w = img.getWidth(), h = img.getHeight();
                int[] px = img.getRGB(0, 0, w, h, null, 0, w);
                long t0 = System.nanoTime();
                List<Ocr.Text> found = ocr.read(px, w, h);
                long ms = (System.nanoTime() - t0) / 1_000_000;
                StringBuilder all = new StringBuilder();
                for (Ocr.Text t : found) all.append(t.label).append(" | ");
                System.out.println("== " + parts[0] + "  " + w + "x" + h + "  " + found.size() + " texts  " + ms + " ms");
                System.out.println("   " + all);
                for (int i = 1; i < parts.length; i++) {
                    String want = parts[i];
                    boolean ok = false;
                    for (Ocr.Text t : found) if (Finder.ocrNorm(t.label).contains(want)) ok = true;
                    System.out.println((ok ? "   ✅ " : "   ❌ ") + want);
                    if (!ok) fails++;
                }
            }
        }
        System.out.println(fails == 0 ? "OCR CHECK PASS" : "OCR CHECK FAIL " + fails);
        System.exit(fails == 0 ? 0 : 1);
    }
}
