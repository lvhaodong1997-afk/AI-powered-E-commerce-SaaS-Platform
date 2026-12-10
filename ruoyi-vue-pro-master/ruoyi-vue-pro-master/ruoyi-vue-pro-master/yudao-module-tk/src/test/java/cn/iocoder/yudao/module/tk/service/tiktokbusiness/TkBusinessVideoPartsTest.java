package cn.iocoder.yudao.module.tk.service.tiktokbusiness;

import cn.iocoder.yudao.module.tk.framework.openapi.TkOpenApiException;
import cn.iocoder.yudao.module.tk.framework.openapi.TkOpenApiSigner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.RandomAccessFile;
import java.io.ByteArrayInputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class TkBusinessVideoPartsTest {
    @TempDir Path dir;

    @Test void exactLimitAndFinalPart() {
        assertDoesNotThrow(() -> TkBusinessVideoParts.validateSize(1_000_000_000));
        assertThrows(TkOpenApiException.class, () -> TkBusinessVideoParts.validateSize(1_000_000_001));
        assertThrows(TkOpenApiException.class, () -> TkBusinessVideoParts.validateSize(0));
        assertEquals(8, TkBusinessVideoParts.count(500_000_000));
        assertEquals(67_108_864, TkBusinessVideoParts.length(500_000_000, 0));
        assertEquals(30_237_952, TkBusinessVideoParts.length(500_000_000, 7));
        assertEquals(15, TkBusinessVideoParts.count(1_000_000_000));
        assertEquals(60_475_904, TkBusinessVideoParts.length(1_000_000_000, 14));
        assertThrows(TkOpenApiException.class, () -> TkBusinessVideoParts.length(1_000_000_000, 15));
    }

    @Test void validatesMp4BoundsAtExactLimitWithoutLoadingIt() throws Exception {
        Path file = dir.resolve("video.mp4");
        try (RandomAccessFile out = new RandomAccessFile(file.toFile(), "rw")) {
            out.writeInt(16); out.writeBytes("ftyp"); out.writeLong(0);
            out.writeInt(8); out.writeBytes("moov");
            out.writeInt(499_999_976); out.writeBytes("mdat");
            out.setLength(500_000_000);
        }
        assertDoesNotThrow(() -> TkBusinessVideoParts.validateMp4(file));
        try (RandomAccessFile out = new RandomAccessFile(file.toFile(), "rw")) { out.setLength(499_999_999); }
        assertThrows(TkOpenApiException.class, () -> TkBusinessVideoParts.validateMp4(file));
    }

    @Test void replayCannotReplaceAnAcceptedPart() throws Exception {
        byte[] good = {1, 2}, changed = {1, 3};
        write(good, good);
        write(good, good);
        assertThrows(TkOpenApiException.class, () -> write(changed, good));
        assertThrows(TkOpenApiException.class, () -> write(changed, changed));
        assertArrayEquals(new byte[]{1, 2}, Files.readAllBytes(dir.resolve("0.part")));
    }

    private void write(byte[] bytes, byte[] expected) throws Exception {
        TkBusinessVideoParts.write(dir, 0, new ByteArrayInputStream(bytes), 2, TkOpenApiSigner.sha256Hex(expected));
    }
}
