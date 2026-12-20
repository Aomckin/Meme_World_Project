package world;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.nio.file.*;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

/** Launch-window-only gallery. No Vault connection, public asset IDs or collection mutations. */
@RestController
@RequestMapping("/study")
class Study {
    static final int COUNT = 200;
    private static final String GRANT = Study.class.getName();
    record Piece(int id, int width, int height, String mime) {}
    record Ticket(String ticket) {}
    private final Path root;
    private final List<Piece> pieces;
    private String ticket;

    @org.springframework.beans.factory.annotation.Autowired
    Study(ObjectMapper mapper, @Value("${world.study.ticket:}") String ticket, Members members) throws IOException {
        this(mapper, members.pilot() ? "" : ticket);
    }

    Study(ObjectMapper mapper, String ticket) throws IOException {
        root = Path.of("../.runtime/java-study").toAbsolutePath().normalize();
        if (ticket.isEmpty()) {
            pieces = List.of();
            return;
        }
        if (!ticket.matches("[a-f0-9]{64}") || !Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)
                || !root.toRealPath().equals(root)) throw new IOException("Invalid private gallery configuration");
        pieces = mapper.readValue(file("manifest.json").toFile(), new TypeReference<>() {});
        if (pieces.size() != COUNT) throw new IOException("Incomplete private gallery");
        int index = 0;
        for (var piece : pieces) {
            if (piece.id() != ++index || !fits(piece.width(), piece.height())
                    || !List.of("image/jpeg", "image/png").contains(piece.mime())) throw new IOException("Invalid study entry");
            file(index + ".original");
            file(index + ".png");
        }
        this.ticket = ticket;
    }

    static boolean fits(int w, int h) {
        return w > 0 && h > 0 && (long)w*h <= 12_000_000 && Math.max(w,h) <= 3L*Math.min(w,h);
    }

    private Path file(String name) throws IOException {
        Path path = root.resolve(name);
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || !path.toRealPath().equals(path))
            throw new IOException("Private gallery file unavailable");
        return path;
    }

    @PostMapping("/unlock")
    synchronized void unlock(@RequestBody Ticket input, HttpServletRequest request) {
        if (ticket == null || !ticket.equals(input.ticket())) throw Problem.missing();
        var session = request.getSession();
        request.changeSessionId();
        session.setAttribute(GRANT, true);
        ticket = null;
    }

    private boolean granted(HttpServletRequest request) {
        var session = request.getSession(false);
        return !pieces.isEmpty() && session != null && Boolean.TRUE.equals(session.getAttribute(GRANT));
    }

    @GetMapping("/status")
    Map<String, Boolean> status(HttpServletRequest request) { return Map.of("available", granted(request)); }

    @GetMapping("/pieces")
    List<Piece> pieces(HttpServletRequest request) {
        if (!granted(request)) throw Problem.missing();
        return pieces;
    }

    @GetMapping("/{id}/{variant:thumbnail|original}")
    ResponseEntity<byte[]> image(HttpServletRequest request, @PathVariable int id, @PathVariable String variant) throws IOException {
        if (!granted(request) || id < 1 || id > pieces.size()) throw Problem.missing();
        boolean thumb = variant.equals("thumbnail");
        var type = thumb ? MediaType.IMAGE_PNG : MediaType.parseMediaType(pieces.get(id-1).mime());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore().cachePrivate()).contentType(type)
            .header("Cross-Origin-Resource-Policy", "same-origin")
            .body(Files.readAllBytes(file(id + (thumb ? ".png" : ".original"))));
    }
}
