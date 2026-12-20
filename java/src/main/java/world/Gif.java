package world;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import javax.imageio.IIOException;

/** Validate the whole stream before ImageIO allocates any frame raster. */
record Gif(int width, int height, int frames, int left, int top, int background) {
    static boolean hasSignature(byte[] bytes) {
        return bytes.length >= 6 && bytes[0] == 'G' && bytes[1] == 'I' && bytes[2] == 'F'
            && bytes[3] == '8' && (bytes[4] == '7' || bytes[4] == '9') && bytes[5] == 'a';
    }

    static Gif inspect(byte[] bytes) throws IIOException {
        if (!hasSignature(bytes)) throw malformed();
        var input = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).position(6);
        try {
            int width = input.getChar(), height = input.getChar();
            long pixels = (long) width * height;
            if (pixels == 0 || width > 8192 || height > 8192 || pixels > 12_000_000)
                throw new IIOException("GIF 宽高各限 8192 像素，画布限 1200 万像素。");
            int global = palette(input.get());
            int bg = input.get() & 255;
            input.get(); // Pixel aspect ratio
            int background = 0;
            if (global != 0) {
                if (bg >= global) throw malformed();
                int pos = input.position() + 3 * bg;
                skip(input, 3 * global);
                background = 0xff000000 | ((input.get(pos) & 255) << 16)
                    | ((input.get(pos + 1) & 255) << 8) | (input.get(pos + 2) & 255);
            }
            int frames = 0, left = 0, top = 0, transparent = -1;
            boolean control = false;
            int[] lengths = new int[4096];
            while (true) {
                switch (input.get() & 255) {
                    case 0x3b -> {
                        if (frames == 0 || control || input.hasRemaining()) throw malformed();
                        return new Gif(width, height, frames, left, top, background);
                    }
                    case 0x21 -> {
                        int label = input.get() & 255;
                        if (label == 0xf9) {
                            if (control || input.get() != 4) throw malformed();
                            control = true;
                            int flags = input.get() & 255;
                            if (flags > 15) throw malformed(); // Reserved bits or disposal method
                            input.getShort(); // Delay
                            int index = input.get() & 255;
                            transparent = (flags & 1) == 0 ? -1 : index;
                            if (input.get() != 0) throw malformed();
                        } else {
                            if (label == 0xff) {
                                if (input.get() != 11) throw malformed();
                                skip(input, 11);
                            } else if (label != 0xfe) throw malformed(); // Only application and comment blocks
                            for (int n; (n = input.get() & 255) != 0;) skip(input, n);
                        }
                    }
                    case 0x2c -> {
                        if (++frames > 120 || pixels * frames > 60_000_000)
                            throw new IIOException("GIF 最多 120 帧，画布像素乘以帧数不能超过 6000 万。");
                        int x = input.getChar(), y = input.getChar(), w = input.getChar(), h = input.getChar();
                        if (w == 0 || h == 0 || x + w > width || y + h > height) throw malformed();
                        int flags = input.get() & 255;
                        if ((flags & 0x18) != 0) throw malformed();
                        int local = palette(flags);
                        skip(input, 3 * local);
                        int colors = local == 0 ? global : local;
                        if (colors == 0 || transparent >= colors) throw malformed();
                        if (frames == 1) {
                            left = x;
                            top = y;
                            if (transparent >= 0) background = 0;
                        }
                        checkCodes(input, lengths, colors, w * h);
                        transparent = -1;
                        control = false;
                    }
                    default -> throw malformed();
                }
            }
        } catch (BufferUnderflowException truncated) {
            throw new IIOException("GIF 数据不完整。", truncated);
        }
    }

    private static int palette(int flags) {
        return (flags & 0x80) == 0 ? 0 : 2 << (flags & 7);
    }

    private static void skip(ByteBuffer input, int n) throws IIOException {
        if (input.remaining() < n) throw malformed();
        input.position(input.position() + n);
    }

    // ImageIO can silently stop at the last row, or accept an early end code. Track
    // only LZW string lengths; ImageIO does the actual pixel decoding and deinterlacing.
    private static void checkCodes(ByteBuffer input, int[] lengths, int colors, int pixels) throws IIOException {
        int min = input.get() & 255;
        if (min < 2 || min > 8) throw malformed();
        int clear = 1 << min, end = clear + 1;
        int bits = min + 1, next = end + 1, previous = 0;
        int buffer = 0, available = 0;
        boolean started = false;
        for (int count; (count = input.get() & 255) != 0;) {
            for (int i = 0; i < count; i++) {
                buffer |= (input.get() & 255) << available;
                available += 8;
                while (available >= bits) {
                    int code = buffer & ((1 << bits) - 1);
                    buffer >>>= bits;
                    available -= bits;
                    if (code == clear) {
                        if (started && previous == 0) throw malformed();
                        started = true;
                        bits = min + 1;
                        next = end + 1;
                        previous = 0;
                        continue;
                    }
                    if (!started) throw malformed();
                    if (code == end) {
                        if (pixels != 0 || i + 1 != count || input.get() != 0) throw malformed();
                        return;
                    }
                    if (code > next || (code == next && previous == 0) || (code < clear && code >= colors))
                        throw malformed();
                    int length = code < clear ? 1 : code == next ? previous + 1 : lengths[code];
                    pixels -= length;
                    if (pixels < 0) throw malformed();
                    if (previous != 0 && next < lengths.length) {
                        lengths[next++] = previous + 1;
                        if (next == 1 << bits && bits < 12) bits++;
                    }
                    previous = length;
                }
            }
        }
        throw malformed();
    }

    private static IIOException malformed() { return new IIOException("GIF 帧或数据格式无效。"); }
}
