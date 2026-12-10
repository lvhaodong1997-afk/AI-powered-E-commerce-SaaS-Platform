package cn.iocoder.yudao.module.tk.service.tiktokbusiness;

import cn.iocoder.yudao.module.tk.framework.openapi.TkOpenApiException;
import cn.iocoder.yudao.module.tk.framework.openapi.TkOpenApiIds;
import cn.iocoder.yudao.module.tk.service.social.TkSocialVideoInspector;
import com.google.common.util.concurrent.Striped;
import lombok.RequiredArgsConstructor;
import lombok.Value;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.locks.Lock;
import java.util.function.Function;
import java.util.stream.Stream;

import static cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkBusinessVideoParts.*;

@Service
@Slf4j
@RequiredArgsConstructor
public class TkBusinessVideoUploadService {
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final TkBusinessOpenService business;
    private final TkSocialVideoInspector videoInspector;
    // Parts are on this instance's disk; locks never hold a DB connection during transfer.
    private final Striped<Lock> uploadLocks = Striped.lock(256);
    private final Semaphore transfers = new Semaphore(4);
    private final Semaphore archives = new Semaphore(1);

    public View start(String query, String connection, String key, long bytes) {
        validateSize(bytes);
        TkBusinessOpenService.Connection c = owner(query, connection, key);
        return tx.execute(status -> {
            // Serialize reservations across the client's connections, not across clients.
            db.queryForObject("SELECT id FROM tk_open_api_client WHERE client_id=? AND deleted=0 FOR UPDATE", Long.class, c.scope.client);
            Upload found = find(c, key, true);
            if (found != null) {
                if (found.size != bytes) throw TkOpenApiException.conflict("BUSINESS_VIDEO_UPLOAD_CONFLICT", "Upload key is bound to a different file size");
                return view(active(found));
            }
            Long open = db.queryForObject("SELECT COUNT(*) FROM tk_business_video_upload"
                    + " WHERE client_id=? AND media_id IS NULL AND expires_at>CURRENT_TIMESTAMP", Long.class, c.scope.client);
            if (open != null && open >= 4) throw TkOpenApiException.tooManyRequests("BUSINESS_VIDEO_UPLOAD_CAPACITY", "Too many unfinished uploads. Complete or cancel one first");
            db.update("INSERT INTO tk_business_video_upload (id,client_id,connection_id,upload_key,file_size,expires_at)"
                    + " VALUES (?,?,?,?,?,CURRENT_TIMESTAMP+INTERVAL 24 HOUR)", TkOpenApiIds.next("bizupload"), c.scope.client, c.id, key, bytes);
            return view(active(find(c, key, false)));
        });
    }

    public View status(String query, String connection, String key) {
        return view(active(find(owner(query, connection, key), key, false)));
    }

    public View chunk(String query, String connection, String key, int index, long contentLength, String hash, InputStream input) {
        TkBusinessOpenService.Connection c = owner(query, connection, key);
        if (hash == null || !hash.matches("[0-9a-f]{64}")) throw invalid("Chunk SHA-256 is required");
        return withTransfer(c, key, transfers, upload -> {
            if (upload.media != null) throw TkOpenApiException.conflict("BUSINESS_VIDEO_UPLOAD_READY", "Upload is already complete; query status");
            int expected = length(upload.size, index);
            if (contentLength >= 0 && contentLength != expected) throw invalid("Incorrect chunk length");
            Path dir = directory(upload.id);
            try {
                Files.createDirectories(dir);
                if (Files.getFileStore(dir).getUsableSpace() < CHUNK + upload.size + 600_000_000L) throw storage();
                write(dir, index, input, expected, hash);
                return view(upload);
            } catch (IOException ex) { throw storage(); }
        });
    }

    public View complete(String query, String connection, String key) {
        TkBusinessOpenService.Connection c = owner(query, connection, key);
        if (active(find(c, key, false)).media != null) return view(active(find(c, key, false)));
        return withTransfer(c, key, archives, upload -> {
            if (upload.media != null) return view(upload);
            Path dir = directory(upload.id), file = dir.resolve("assembled.mp4");
            String suffix = upload.id.substring("bizupload_".length()), media = "bizmedia_" + suffix;
            try {
                if (Files.getFileStore(dir).getUsableSpace() < upload.size + 600_000_000L) throw storage();
                assemble(dir, upload.size, file);
                videoInspector.requireVideoTrack(file);
                String url = business.archiveVideo(c, new DiskVideo(file, upload.size), suffix);
                tx.executeWithoutResult(status -> {
                    business.recordMedia(c, media, url, "VIDEO");
                    db.update("UPDATE tk_business_video_upload SET media_id=? WHERE id=?", media, upload.id);
                });
                try { clean(upload.id); } catch (IOException ex) { log.warn("Deferred Business video cleanup for {}", upload.id); }
                return view(new Upload(upload.id, upload.size, media, upload.expiresAt));
            } catch (IllegalArgumentException ex) { throw invalid("MP4 must contain a readable video track"); }
            catch (IOException | IllegalStateException ex) { throw storage(); }
            finally { try { Files.deleteIfExists(file); } catch (IOException ex) { log.warn("Failed to remove assembled Business video {}", upload.id); } }
        });
    }

    public boolean cancel(String query, String connection, String key) {
        TkBusinessOpenService.Connection c = owner(query, connection, key);
        Upload found = find(c, key, false);
        if (found == null) return true;
        Lock lock = uploadLocks.get(found.id);
        if (!lock.tryLock()) throw busy();
        try {
            if (found.media != null) return false;
            Upload upload = find(c, key, false);
            if (upload == null) return true;
            if (!found.id.equals(upload.id)) throw busy();
            if (upload.media != null) return false;
            remove(upload.id);
            return true;
        } finally { lock.unlock(); }
    }

    @Scheduled(initialDelay = 300_000, fixedDelay = 300_000)
    public void reapExpired() {
        for (String id : db.queryForList("SELECT id FROM tk_business_video_upload WHERE expires_at<=CURRENT_TIMESTAMP LIMIT 100", String.class)) {
            Lock lock = uploadLocks.get(id);
            if (!lock.tryLock()) continue;
            try {
                if (!db.queryForList("SELECT id FROM tk_business_video_upload WHERE id=? AND expires_at<=CURRENT_TIMESTAMP", String.class, id).isEmpty()) remove(id);
            } catch (RuntimeException ex) { log.warn("Deferred expired Business video cleanup for {}", id, ex); }
            finally { lock.unlock(); }
        }
    }

    private View withTransfer(TkBusinessOpenService.Connection c, String key, Semaphore slots, Function<Upload, View> action) {
        Upload found = active(find(c, key, false));
        Lock lock = uploadLocks.get(found.id);
        if (!lock.tryLock()) throw busy();
        try {
            Upload upload = active(find(c, key, false));
            if (!upload.id.equals(found.id)) throw missing();
            if (!slots.tryAcquire()) throw busy();
            try { return action.apply(upload); }
            finally { slots.release(); }
        } finally { lock.unlock(); }
    }

    private TkBusinessOpenService.Connection owner(String query, String connection, String key) {
        if (key == null || !key.matches("[0-9a-f]{64}")) throw invalid("Upload key must contain 64 lowercase hex characters");
        TkBusinessOpenService.Scope scope = TkBusinessOpenService.scope(query, "publish");
        if (!scope.relay()) throw missing();
        return business.connection(scope, connection);
    }

    private static final RowMapper<Upload> UPLOAD = (rs, index) -> new Upload(rs.getString("id"), rs.getLong("file_size"),
            rs.getString("media_id"), rs.getTimestamp("expires_at").toInstant());

    private Upload find(TkBusinessOpenService.Connection c, String key, boolean lock) {
        return db.query("SELECT id,file_size,media_id,expires_at FROM tk_business_video_upload WHERE client_id=? AND connection_id=? AND upload_key=?"
                + (lock ? " FOR UPDATE" : ""), UPLOAD, c.scope.client, c.id, key).stream().findFirst().orElse(null);
    }

    private Upload active(Upload upload) {
        if (upload == null) throw missing();
        if (!upload.expiresAt.isAfter(Instant.now())) throw new TkOpenApiException("BUSINESS_VIDEO_UPLOAD_EXPIRED", "Upload session expired", 410);
        return upload;
    }

    private View view(Upload upload) {
        try {
            return new View(upload.id, upload.media == null ? "UPLOADING" : "READY", upload.size, CHUNK,
                    count(upload.size), upload.media == null ? uploaded(directory(upload.id), upload.size) : Collections.emptyList(),
                    upload.media, upload.expiresAt.toString());
        } catch (IOException ex) { throw storage(); }
    }

    private static Path directory(String id) {
        if (!id.matches("bizupload_[0-9a-f]{32}")) throw new IllegalArgumentException("Invalid stored upload ID");
        return Paths.get(System.getProperty("java.io.tmpdir"), "tk-business-video-v2", id);
    }

    private void remove(String id) {
        try { clean(id); } catch (IOException ex) { throw storage(); }
        db.update("DELETE FROM tk_business_video_upload WHERE id=?", id);
    }

    private static void clean(String id) throws IOException {
        Path dir = directory(id);
        if (!Files.isDirectory(dir)) return;
        try (Stream<Path> files = Files.list(dir)) {
            for (Iterator<Path> it = files.iterator(); it.hasNext();) Files.deleteIfExists(it.next());
        }
        Files.deleteIfExists(dir);
    }

    private static TkOpenApiException storage() { return TkOpenApiException.unavailable("BUSINESS_STORAGE_UNAVAILABLE", "Business upload storage is unavailable"); }
    private static TkOpenApiException missing() { return TkOpenApiException.notFound("BUSINESS_RESOURCE_NOT_FOUND", "Business resource not found"); }
    private static TkOpenApiException busy() { return TkOpenApiException.tooManyRequests("BUSINESS_VIDEO_UPLOAD_BUSY", "Retry the same upload later"); }

    @Value private static class Upload { String id; long size; String media; Instant expiresAt; }
    @Value public static class View { String uploadId, state; long fileSize; int chunkSize, totalChunks; List<Integer> uploadedChunks; String mediaId, expiresAt; }

    @Value private static class DiskVideo implements MultipartFile {
        Path path;
        long size;
        @Override public String getName() { return "file"; }
        @Override public String getOriginalFilename() { return "media.mp4"; }
        @Override public String getContentType() { return "video/mp4"; }
        @Override public boolean isEmpty() { return size == 0; }
        @Override public byte[] getBytes() { throw new UnsupportedOperationException("Use getInputStream for large videos"); }
        @Override public InputStream getInputStream() throws IOException { return Files.newInputStream(path); }
        @Override public void transferTo(File dest) throws IOException { Files.copy(path, dest.toPath(), StandardCopyOption.REPLACE_EXISTING); }
    }
}
