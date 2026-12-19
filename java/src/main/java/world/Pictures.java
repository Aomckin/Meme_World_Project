package world;

import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

final class Pictures {
    record Info(String digest, String mime, int width, int height) {}

    static Info verify(byte[] bytes) {
        if (bytes.length == 0 || bytes.length > 8 * 1024 * 1024) throw new Problem(422, "请选择不超过 8 MiB 的图片。");
        try (var stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(stream);
            if (!readers.hasNext()) throw invalid();
            var reader = readers.next();
            try {
                reader.setInput(stream, true, true);
                String mime = switch (reader.getFormatName().toUpperCase(java.util.Locale.ROOT)) {
                    case "PNG" -> "image/png";
                    case "JPEG" -> "image/jpeg";
                    default -> throw invalid();
                };
                int width = reader.getWidth(0), height = reader.getHeight(0);
                if (width <= 0 || height <= 0 || (long) width * height > 12_000_000) {
                    throw new Problem(422, "图片尺寸无效或超过 1200 万像素。");
                }
                reader.read(0); // Validate the payload, not just its filename or header.
                var sha = MessageDigest.getInstance("SHA-256");
                return new Info(HexFormat.of().formatHex(sha.digest(bytes)), mime, width, height);
            } finally {
                reader.dispose();
            }
        } catch (IOException | IllegalArgumentException invalid) {
            throw invalid();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static Problem invalid() { return new Problem(422, "请选择可解码的 PNG 或 JPEG 图片。"); }

    static byte[] thumbnail(byte[] content) throws IOException {
        var original = ImageIO.read(new ByteArrayInputStream(content));
        if (original == null) throw new IOException("Unreadable original");
        double scale = Math.min(1, 640.0 / Math.max(original.getWidth(), original.getHeight()));
        int w = Math.max(1, (int)Math.round(original.getWidth() * scale));
        int h = Math.max(1, (int)Math.round(original.getHeight() * scale));
        var result = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        var g = result.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(original, 0, 0, w, h, null);
        } finally { g.dispose(); }
        var output = new ByteArrayOutputStream();
        ImageIO.write(result, "png", output);
        return output.toByteArray();
    }
}
