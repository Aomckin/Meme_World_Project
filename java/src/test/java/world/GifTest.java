package world;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Random;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.*;

class GifTest {
    // Two-color screen, followed by 1x1 frames alternating red/blue, with explicit LZW end codes.
    private static byte[] gif(int width, int height, int frames) {
        var out = new ByteArrayOutputStream();
        out.writeBytes(HexFormat.of().parseHex("474946383961"));
        out.write(width); out.write(width >>> 8);
        out.write(height); out.write(height >>> 8);
        out.writeBytes(HexFormat.of().parseHex("800100ff00000000ff"));
        for (int i = 0; i < frames; i++) {
            out.writeBytes(HexFormat.of().parseHex("21f904010a0001002c0000000001000100000202"));
            out.write(i % 2 == 0 ? 0x44 : 0x4c);
            out.write(1);
            out.write(0);
        }
        out.write(0x3b);
        return out.toByteArray();
    }

    @Test void digestCoversOriginalAnimationButPreviewShowsOnlyFirstFrameOnScreen() throws Exception {
        var bytes = gif(4, 3, 2);
        bytes[28] = 2; // Position first frame on the logical screen.
        bytes[30] = 1;
        var original = bytes.clone();
        var info = Pictures.verify(bytes);
        assertThat(info.mime()).isEqualTo("image/gif");
        assertThat(info.width()).isEqualTo(4);
        assertThat(info.height()).isEqualTo(3);
        assertThat(info.digest()).isEqualTo(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)));
        assertThat(Pictures.verify(original)).isEqualTo(info);
        var preview = Pictures.thumbnail(bytes);
        assertThat(Pictures.verify(preview).mime()).isEqualTo("image/png");
        var png = ImageIO.read(new ByteArrayInputStream(preview));
        assertThat(png.getWidth()).isEqualTo(4);
        assertThat(png.getHeight()).isEqualTo(3);
        assertThat(png.getRGB(2, 1)).isEqualTo(0xffff0000);
        assertThat(png.getRGB(0, 0)).isZero();
        assertThat(bytes).isEqualTo(original);
        bytes[bytes.length - 4] = 0x44; // Same first frame, different second frame.
        assertThat(Pictures.verify(bytes).digest()).isNotEqualTo(info.digest());
        assertThat(Pictures.thumbnail(bytes)).isEqualTo(preview);
    }

    @Test void acceptsEncoderOutputWithDictionaryGrowthAndScalesTheFullScreen() throws Exception {
        var image = new BufferedImage(800, 400, BufferedImage.TYPE_BYTE_INDEXED);
        new Random(42).nextBytes(((java.awt.image.DataBufferByte) image.getRaster().getDataBuffer()).getData());
        var out = new ByteArrayOutputStream();
        ImageIO.write(image, "gif", out);
        byte[] content = out.toByteArray();
        assertThat(Pictures.verify(content).width()).isEqualTo(800);
        var preview = Pictures.verify(Pictures.thumbnail(content));
        assertThat(preview.mime()).isEqualTo("image/png");
        assertThat(preview.width()).isEqualTo(640);
        assertThat(preview.height()).isEqualTo(320);
    }

    @Test void boundsTheWholeCanvasForEveryFrameEvenForTinyUpdates() {
        assertThat(Pictures.verify(gif(8192, 1, 120)).width()).isEqualTo(8192);
        assertThat(Pictures.verify(gif(4000, 3000, 5)).height()).isEqualTo(3000);
        rejected(gif(1, 1, 121));
        rejected(gif(4000, 3000, 6));
        rejected(gif(4001, 3000, 1));
        rejected(gif(8193, 1, 1));
        rejected(gif(1, 8193, 1));
        rejected(gif(0, 1, 1));
        rejected(gif(65535, 65535, 1));
        rejected(Arrays.copyOf(gif(1, 1, 1), 8 * 1024 * 1024 + 1));
    }

    @Test void rejectsBrokenLaterFramesEvenWithIntactTrailer() {
        var valid = gif(2, 1, 2);
        int second = 19 + 23;
        for (int[] change : new int[][] {
            {second + 9, 2},   // x offset outside screen
            {second + 13, 0},  // empty frame
            {second + 13, 2},  // early end: one decoded pixel instead of two
            {second + 18, 1},  // invalid minimum code size
            {second + 19, 7},  // block runs beyond input
            {second + 20, 0x54}, // palette index outside the two-entry table
            {second + 21, 0},  // no end code
            {second + 22, 1}   // missing block terminator
        }) {
            var bad = valid.clone();
            bad[change[0]] = (byte) change[1];
            rejected(bad);
        }
        rejected(gif(1, 1, 0));
        rejected(Arrays.copyOf(valid, valid.length - 1));
        rejected(Arrays.copyOf(valid, valid.length + 1));
    }

    private static void rejected(byte[] bytes) {
        assertThatThrownBy(() -> Pictures.verify(bytes)).isInstanceOfSatisfying(Problem.class,
            error -> assertThat(error.status).isEqualTo(422));
    }
}
