package world;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import javax.imageio.ImageIO;

/** Original landscape and portrait fixtures; no files or external media as input. */
final class Drawings {
    static byte[] moon() throws IOException {
        var image = new BufferedImage(960, 660, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(new Color(0x15383d));
        g.fillRect(0, 0, 960, 660);
        g.setColor(new Color(0xedb15f));
        g.fillOval(438, 52, 394, 394);
        g.setColor(new Color(0xf8dcaa));
        g.setStroke(new BasicStroke(3));
        for (int[] star : new int[][]{{45,140}, {172,210}, {265,67}, {897,101}, {365,170}}) {
            int x = star[0], y = star[1];
            g.drawLine(x, y - 6, x, y + 6);
            g.drawLine(x - 6, y, x + 6, y);
        }
        g.setColor(new Color(0x55867c));
        g.fillPolygon(new int[]{0,230,533,960,960,0}, new int[]{385,209,404,220,660,660}, 6);
        g.setColor(new Color(0x2d5c59));
        g.fillPolygon(new int[]{0,357,960,960,0}, new int[]{482,324,487,660,660}, 5);
        g.setColor(new Color(0xb8633c));
        g.fillRect(0, 522, 960, 138);
        g.setColor(new Color(0xffcd89));
        g.fillRect(0, 538, 960, 11);
        g.setColor(new Color(0x172c30));
        g.fillPolygon(new int[]{585,573,613,656,691,686}, new int[]{385,315,342,342,315,385}, 6);
        g.fillOval(577, 345, 113, 90);
        g.fillOval(568, 398, 134, 132);
        g.setStroke(new BasicStroke(18));
        g.drawArc(658, 425, 125, 100, 45, -155);
        g.dispose();
        return png(image);
    }

    static byte[] forest() throws IOException {
        var image = new BufferedImage(560, 680, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setColor(new Color(0xe4c895));
        g.fillRect(0, 0, 560, 680);
        g.setColor(new Color(0xbd5d3d));
        g.fillOval(110, 72, 340, 340);
        g.setColor(new Color(0x4e7566));
        g.fillPolygon(new int[]{0,350,560,560,0}, new int[]{260,450,300,680,680}, 5);
        g.setColor(new Color(0x24413a));
        g.fillPolygon(new int[]{0,120,560,560,0}, new int[]{420,363,522,680,680}, 5);
        g.setColor(new Color(0x173031));
        for (int x : new int[]{106,175,348,453}) {
            int y = 560 - x / 4;
            g.fillPolygon(new int[]{x,x-40,x+42}, new int[]{y-135,y,y}, 3);
        }
        g.dispose();
        return png(image);
    }

    static byte[] sunset(int n) throws IOException {
        // Exercise portraits, panoramas and square images on the same desk, not just equal-size tiles.
        int width = switch (n % 5) { case 0 -> 112; case 1 -> 264; case 2 -> 154; case 3 -> 320; default -> 208; };
        int height = 154;
        var image = new BufferedImage(width,height,BufferedImage.TYPE_INT_RGB);
        var g = image.createGraphics();
        int[] sky = {0xedba76,0x376576,0xcc6b4b,0xa5bab0,0x323c54,0xe9cb97,0x73849b};
        g.setColor(new Color(sky[n % sky.length] + n)); g.fillRect(0,0,width,height);
        int radius = 20 + n*13%34, x = width/4 + n*31%(width/2);
        g.setColor(new Color(0xffedc5)); g.fillOval(x-radius,11+n*11%35,radius*2,radius*2);
        g.setColor(new Color(n%2==0 ? 0x597b6f : 0x7d4c42));
        g.fillPolygon(new int[]{0,width/3,width*3/5,width,width,0},new int[]{108,56+n%36,94,63,154,154},6);
        g.setColor(new Color(n%3==0 ? 0x233241 : 0x20443f));
        g.fillPolygon(new int[]{0,width/2,width,width,0},new int[]{96+n%37,134-n%42,82+n%43,154,154},5);
        g.fillRect(0,145,width,9);
        g.dispose();
        return png(image);
    }

    private static byte[] png(BufferedImage image) throws IOException {
        var out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }
}
