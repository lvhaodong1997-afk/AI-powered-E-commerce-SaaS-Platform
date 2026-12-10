package cn.iocoder.yudao.module.tk.service.tiktokbusiness;

import com.aliyun.oss.model.PartSummary;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkUploadSessionDO;
import cn.iocoder.yudao.module.tk.service.scope.TkUserScope;
import cn.iocoder.yudao.module.tk.service.upload.TkUploadSessionAccessPolicy;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

class TkTtoMultipartUploadTest {
    @Test
    void usesRegionWithoutTheEndpointPrefixInV4Signatures() {
        assertEquals("cn-beijing", TkTtoMultipartUpload.signingRegion("cn-beijing"));
        assertEquals("cn-beijing", TkTtoMultipartUpload.signingRegion("oss-cn-beijing"));
    }

    @Test
    void onlyCompletedOwnMediaCanBeSubmittedForTheSelectedCompany() {
        String url = "https://tkpublish.fnn.net.cn/example.mp4";
        TkUserScope user = new TkUserScope(7L, 11L, null, 2L);
        TkUploadSessionDO session = new TkUploadSessionDO().setStorageMode("tto-oss")
                .setCompanyId(2L).setStorageUrl(url).setStatus("UPLOADING");
        session.setTenantId(11L);
        session.setCreator("7");
        assertFalse(TkTtoMultipartUpload.canPublish(session, user, 11L, 2L, url));
        session.setStatus("COMPLETED");
        assertTrue(TkTtoMultipartUpload.canPublish(session, user, 11L, 2L, url));
        assertFalse(TkTtoMultipartUpload.canPublish(session, user, 11L, 3L, url));
        assertFalse(TkTtoMultipartUpload.canPublish(session, user, 11L, 2L, url + "-other"));
    }

    @Test
    void restrictsSessionsToTheirCreatorAndTenantAndRejectsGenericAccess() {
        LocalDateTime now = LocalDateTime.now();
        TkUploadSessionDO session = new TkUploadSessionDO().setStorageMode("tto-oss")
                .setStatus("UPLOADING").setExpiresAt(now.plusMinutes(1));
        session.setTenantId(11L);
        session.setCreator("7");
        assertTrue(TkTtoMultipartUpload.owns(session, new TkUserScope(7L, 11L, null, 2L), now));
        assertFalse(TkTtoMultipartUpload.owns(session, new TkUserScope(8L, 11L, null, 2L), now));
        assertFalse(TkTtoMultipartUpload.owns(session, new TkUserScope(7L, 12L, null, 2L), now));
        assertFalse(TkTtoMultipartUpload.owns(session, new TkUserScope(7L, 11L, null, 2L), now.plusMinutes(1)));
        assertFalse(TkUploadSessionAccessPolicy.canAccess(session, now));
        assertFalse(TkUploadSessionAccessPolicy.canAccessCompleted(session.setStatus("COMPLETED"), now));
    }

    @Test
    void enforcesVideoSizeLimit() {
        assertEquals(8, TkTtoMultipartUpload.partCount(500_000_000));
        assertEquals(15, TkTtoMultipartUpload.partCount(1_000_000_000L));
        assertThrows(IllegalArgumentException.class, () -> TkTtoMultipartUpload.partCount(1_000_000_001L));
        assertThrows(IllegalArgumentException.class, () -> TkTtoMultipartUpload.partCount(0));
    }

    @Test
    void rejectsMissingDuplicateOrWrongParts() {
        long chunk = 64L * 1024 * 1024;
        assertEquals(2, TkTtoMultipartUpload.verifyParts(chunk + 1,
                Arrays.asList(part(1, chunk), part(2, 1))).size());
        assertThrows(IllegalArgumentException.class, () -> TkTtoMultipartUpload.verifyParts(chunk + 1,
                Collections.singletonList(part(1, chunk))));
        assertThrows(IllegalArgumentException.class, () -> TkTtoMultipartUpload.verifyParts(chunk + 1,
                Arrays.asList(part(1, chunk), part(1, 1))));
        assertThrows(IllegalArgumentException.class, () -> TkTtoMultipartUpload.verifyParts(chunk + 1,
                Arrays.asList(part(1, chunk), part(2, 2))));
    }

    private static PartSummary part(int number, long size) {
        PartSummary part = new PartSummary();
        part.setPartNumber(number);
        part.setSize(size);
        part.setETag("etag-" + number);
        return part;
    }
}
