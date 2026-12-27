package com.siyuan.giftclaim;

import java.awt.image.BufferedImage;
import java.io.File;

/** Prints where CloseX and CloseRing find a close button in each picture: java RingCheck <image>... */
public class RingCheck {
    public static void main(String[] a) throws Exception {
        for (String f : a) {
            BufferedImage im = javax.imageio.ImageIO.read(new File(f));
            int w = im.getWidth(), h = im.getHeight();
            if (w < 2000 && w > h) {            // the app's evidence pictures are reduced; it searches the full screen
                BufferedImage big = new BufferedImage(2400, 2400 * h / w, BufferedImage.TYPE_INT_RGB);
                java.awt.Graphics2D g = big.createGraphics();
                g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                g.drawImage(im, 0, 0, big.getWidth(), big.getHeight(), null);
                g.dispose();
                im = big;
                w = im.getWidth();
                h = im.getHeight();
            }
            int[] px = im.getRGB(0, 0, w, h, null, 0, w);
            long t = System.nanoTime();
            int[] x = CloseX.find(px, w, h);
            long t1 = System.nanoTime();
            int[] ring = CloseRing.find(px, w, h);
            System.out.println(String.format("%-34s × %-10s %4dms   ring %-10s %4dms", f.replaceAll(".*/(diag\\d/)?(evidence/)?", "$1"),
                    x == null ? "-" : x[0] + "," + x[1], (t1 - t) / 1000000, ring == null ? "-" : ring[0] + "," + ring[1],
                    (System.nanoTime() - t1) / 1000000));
        }
    }
}
