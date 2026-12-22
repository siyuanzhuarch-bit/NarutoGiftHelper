package com.siyuan.giftclaim;

import java.awt.image.BufferedImage;
import java.io.File;

/** Prints where CloseRing finds a close button in each picture: java RingCheck <image>... */
public class RingCheck {
    public static void main(String[] a) throws Exception {
        for (String f : a) {
            BufferedImage im = javax.imageio.ImageIO.read(new File(f));
            int w = im.getWidth(), h = im.getHeight();
            int[] px = im.getRGB(0, 0, w, h, null, 0, w);
            long t = System.nanoTime();
            int[] at = CloseRing.find(px, w, h);
            System.out.println(f.replaceAll(".*/", "") + " " + w + "x" + h + " " + (at == null ? "-" : at[0] + "," + at[1])
                    + " " + (System.nanoTime() - t) / 1000000 + "ms");
        }
    }
}
