package world;

import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Conditional;
import org.springframework.stereotype.Component;

/** Single-writer pilot. PrivateStore holds its write lock from this check through CREATE_NEW. */
@Component
@Conditional(OriginalPilot.class)
class MediaCapacity {
    private final long maximum;
    private final long reserve;

    MediaCapacity(@Value("${world.media.max-bytes:21474836480}") long maximum,
                  @Value("${world.media.min-free-bytes:2147483648}") long reserve) {
        if (maximum <= 0 || reserve <= 0) throw new IllegalArgumentException("Media capacity and disk reserve must be positive");
        this.maximum = maximum;
        this.reserve = reserve;
    }

    // Only a refusal before creating a file allows the caller to release its upload attempt immediately.
    static final class Refusal extends IOException {
        final Problem problem;
        Refusal(Problem problem) {
            super(problem.code);
            this.problem = problem;
        }
    }

    long usableBytes(Path root) throws IOException {
        return Files.getFileStore(root).getUsableSpace();
    }

    void check(Path root, int bytes) throws Refusal {
        try {
            if (usableBytes(root) - bytes < reserve)
                throw new Refusal(new Problem(507,"DISK_RESERVE","磁盘余量不足，暂停保存图片。请联系馆员。"));
            // Count physical copies, including unpublished originals, previews and pending cleanup.
            long remaining = maximum - bytes;
            if (remaining < 0) throw full();
            try (var entries = Files.newDirectoryStream(root)) {
                for (Path path : entries) {
                    var attrs = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                    // PrivateStore is flat. Never follow a link or silently omit an unexpected subtree.
                    if (!attrs.isRegularFile()) throw new IOException("Unexpected entry in media directory");
                    if ((remaining -= attrs.size()) < 0) throw full();
                }
            }
        } catch (Refusal refused) {
            throw refused;
        } catch (IOException | DirectoryIteratorException | SecurityException unavailable) {
            org.slf4j.LoggerFactory.getLogger(MediaCapacity.class).warn("Media capacity check unavailable", unavailable);
            throw new Refusal(new Problem(503, "MEDIA_CHECK_UNAVAILABLE", "暂时无法核对媒体空间，请稍后重试。"));
        }
    }

    private static Refusal full() {
        return new Refusal(new Problem(507,"MEDIA_CAPACITY","馆藏媒体容量不足，暂停保存图片。请联系馆员。"));
    }
}
