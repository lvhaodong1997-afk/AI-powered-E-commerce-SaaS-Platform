package cn.iocoder.yudao.module.tk.service.tiktokbusiness;

import cn.iocoder.yudao.module.tk.framework.openapi.TkOpenApiException;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;

final class TkBusinessVideoParts {
    static final long LIMIT = 1_000_000_000L;
    static final int CHUNK = 64 * 1024 * 1024;

    static void validateSize(long size) {
        if (size <= 0 || size > LIMIT) throw invalid("MP4 must be between 1 and " + LIMIT + " bytes");
    }

    static int count(long size) { return (int) ((size + CHUNK - 1) / CHUNK); }

    static int length(long size, int index) {
        if (index < 0 || index >= count(size)) throw invalid("Invalid chunk index");
        return (int) Math.min(CHUNK, size - (long) index * CHUNK);
    }

    static List<Integer> uploaded(Path dir, long size) throws IOException {
        List<Integer> result = new ArrayList<>();
        for (int i = 0; i < count(size); i++) {
            Path part = part(dir, i);
            if (Files.isRegularFile(part) && Files.size(part) == length(size, i)) result.add(i);
        }
        return result;
    }

    static void write(Path dir, int index, InputStream input, int expected, String expectedHash) throws IOException {
        Files.createDirectories(dir);
        Path part = part(dir, index);
        Path tmp = Files.createTempFile(dir, ".chunk-", ".tmp");
        try {
            MessageDigest digest = digest();
            try (OutputStream out = Files.newOutputStream(tmp)) {
                byte[] buffer = new byte[64 * 1024];
                int remaining = expected;
                while (remaining > 0) {
                    int read = input.read(buffer, 0, Math.min(buffer.length, remaining));
                    if (read < 0) throw invalid("Incorrect chunk length");
                    out.write(buffer, 0, read);
                    digest.update(buffer, 0, read);
                    remaining -= read;
                }
                if (input.read() != -1) throw invalid("Incorrect chunk length");
            }
            byte[] actual = digest.digest();
            if (!hex(actual).equals(expectedHash)) throw invalid("Chunk SHA-256 does not match the signature");
            if (Files.exists(part)) {
                if (Files.size(part) != expected || !MessageDigest.isEqual(actual, hash(part))) {
                    throw TkOpenApiException.conflict("BUSINESS_VIDEO_CHUNK_CONFLICT", "Chunk already stored with different bytes");
                }
                return;
            }
            Files.move(tmp, part, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private static byte[] hash(Path path) throws IOException {
        MessageDigest digest = digest();
        try (InputStream in = Files.newInputStream(path)) {
            byte[] buffer = new byte[64 * 1024];
            for (int read; (read = in.read(buffer)) != -1;) digest.update(buffer, 0, read);
        }
        return digest.digest();
    }

    private static MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
    }

    private static String hex(byte[] digest) {
        StringBuilder result = new StringBuilder(64);
        for (byte b : digest) result.append(Character.forDigit((b & 255) >>> 4, 16)).append(Character.forDigit(b & 15, 16));
        return result.toString();
    }

    static void assemble(Path dir, long size, Path output) throws IOException {
        if (uploaded(dir, size).size() != count(size)) throw invalid("Upload is missing chunks");
        try (OutputStream out = Files.newOutputStream(output)) {
            for (int i = 0; i < count(size); i++) Files.copy(part(dir, i), out);
        }
        if (Files.size(output) != size) throw invalid("Assembled file size does not match");
        validateMp4(output);
    }

    // Check container boundaries without decoding the video or loading it into memory.
    static void validateMp4(Path path) throws IOException {
        try (RandomAccessFile file = new RandomAccessFile(path.toFile(), "r")) {
            long length = file.length(), offset = 0;
            boolean movie = false, content = false;
            int boxes = 0;
            while (offset < length) {
                if (length - offset < 8 || ++boxes > 100_000) throw invalid("Invalid MP4 container");
                file.seek(offset);
                long size = Integer.toUnsignedLong(file.readInt());
                int type = file.readInt(), header = 8;
                if (size == 1) {
                    if (length - offset < 16) throw invalid("Invalid MP4 container");
                    size = file.readLong();
                    header = 16;
                } else if (size == 0) size = length - offset;
                if (size < header || size > length - offset || (offset == 0 && (type != 0x66747970 || size < header + 8))) {
                    throw invalid("Invalid MP4 container");
                }
                movie |= type == 0x6d6f6f76;
                content |= type == 0x6d646174 && size > header;
                offset += size;
            }
            if (!movie || !content) throw invalid("MP4 is missing movie or media data");
        }
    }

    private static Path part(Path dir, int index) { return dir.resolve(index + ".part"); }

    static TkOpenApiException invalid(String message) {
        return TkOpenApiException.badRequest("BUSINESS_VIDEO_UPLOAD_INVALID", message);
    }

    private TkBusinessVideoParts() { }
}
