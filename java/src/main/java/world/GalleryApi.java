package world;

import java.io.IOException;
import java.security.Principal;
import java.util.List;
import java.util.UUID;
import org.springframework.http.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
class GalleryApi {
    private final Catalog catalog;
    private final Intake intake;
    private final PrivateStore store;
    private final MediaJobs jobs;
    private final Thumbnails previews;
    private final UploadQuota quota;

    GalleryApi(Catalog catalog, Intake intake, PrivateStore store, MediaJobs jobs, Thumbnails previews, UploadQuota quota) {
        this.quota = quota;
        this.previews = previews;
        this.catalog = catalog;
        this.intake = intake;
        this.store = store;
        this.jobs = jobs;
    }

    @PostMapping("/api/contributions")
    Intake.Receipt contribute(Principal user, @RequestParam UUID requestId, @RequestParam String destination,
                               @RequestParam String title, @RequestParam MultipartFile image,
                               jakarta.servlet.http.HttpServletResponse response) throws IOException {
        if (!destination.equals("public")) throw new Problem(422, "只接受明确的公共贡献。");
        long wait = quota.acquire(user.getName());
        if (wait > 0) {
            long seconds = Math.ceilDiv(wait, 1000);
            response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(seconds));
            throw new Problem(429, "上传过于频繁，请在 " + seconds + " 秒后重试。");
        }
        return intake.contribute(user.getName(), requestId, title, image.getBytes());
    }

    @GetMapping("/api/holdings")
    List<Catalog.Card> holdings() { return catalog.holdings(); }

    @GetMapping("/api/collection")
    List<Catalog.Entry> collection(Principal user) { return catalog.collection(user.getName()); }

    @GetMapping("/api/collection/ids")
    List<Long> savedIds(Principal user) { return catalog.savedIds(user.getName()); }

    @PostMapping("/api/collection/{id}")
    @Transactional
    void collect(Principal user, @PathVariable long id, @RequestParam(required=false) Long exhibitionId) {
        if (exhibitionId != null && catalog.publicExhibit(exhibitionId, id) == null)
            throw new Problem(404, "展览已撤回或展项已移出，请刷新展览。");
        if (catalog.lockActive(id) == null) throw Problem.missing();
        catalog.collect(user.getName(), id);
    }

    record Note(String note) {}
    @PutMapping("/api/collection/{id}")
    void edit(Principal user, @PathVariable long id, @RequestBody Note note) {
        if (note.note() == null || note.note().length() > 500) throw new Problem(422, "笔记限 500 字。");
        if (catalog.edit(user.getName(), id, note.note()) == 0) throw Problem.missing();
    }

    @GetMapping("/media/{id}/{variant:original|thumbnail|download}")
    ResponseEntity<byte[]> media(@PathVariable long id, @PathVariable String variant) throws IOException {
        var media = catalog.media(id);
        boolean thumb = variant.equals("thumbnail");
        if (media == null || (thumb && media.thumbnail() == null)) throw Problem.missing();
        var response = ResponseEntity.ok().cacheControl(CacheControl.noStore().cachePrivate())
            .contentType(thumb ? MediaType.IMAGE_PNG : MediaType.parseMediaType(media.mime()));
        if (variant.equals("download")) {
            String suffix = media.mime().equals("image/png") ? ".png" : ".jpg";
            response.header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=world-" + id + suffix);
        }
        // Always resolve current visibility in MySQL, even for hot previews.
        return response.body(thumb ? previews.read(media.thumbnail()) : store.read(media.original()));
    }

    @GetMapping("/api/admin/holdings")
    List<Catalog.Listing> admin() { return catalog.listings(); }

    @PostMapping("/api/admin/holdings/{id}/{action:suspend|restore}")
    void manage(@PathVariable long id, @PathVariable String action) {
        var change = new Artifact();
        change.id = id;
        change.active = action.equals("restore");
        if (catalog.updateById(change) == 0) throw Problem.missing();
    }

    @GetMapping("/api/admin/jobs")
    List<MediaJobs.Status> jobs() { return jobs.status(); }

    @PostMapping("/api/admin/jobs/{id}/retry")
    void retry(@PathVariable long id) { jobs.retry(id); }
}
