package cn.iocoder.yudao.module.tk.service.open.youtube;

import cn.iocoder.yudao.module.tk.dal.dataobject.openapi.TkOpenYouTubeMediaDO;
import cn.iocoder.yudao.module.tk.dal.mysql.openapi.TkOpenYouTubeMediaMapper;
import cn.iocoder.yudao.module.tk.framework.config.TkGenerationProperties;
import cn.iocoder.yudao.module.tk.framework.openapi.TkOpenApiException;
import cn.iocoder.yudao.module.tk.service.channel.TkOpenYouTubeAccess;
import cn.iocoder.yudao.module.tk.service.upload.TkLocalUploadStorageService;
import cn.iocoder.yudao.module.tk.service.upload.TkOssObjectStorageService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;

import java.io.ByteArrayInputStream;
import java.net.HttpURLConnection;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TkOpenYouTubeSourceTest {
    private static final String ETAG = "0123456789abcdef0123456789abcdef";
    private static final String ORIGIN = "https://source-media.oss-cn-beijing.aliyuncs.com";
    private static final String KEY = "TK/Finished/1/test.mp4";
    private static final String REG = "01234567-89ab-cdef-0123-456789abcdef";

    @Test
    void onlyAllowsConfiguredClientWorkspaceAndObjectPrefix() {
        TkOpenYouTubeSource.Settings settings = new TkOpenYouTubeSource.Settings();
        settings.setClientId("jiying");
        settings.setWorkspaceId("provider");
        settings.setOrigin(ORIGIN);
        settings.setPrefixes(Collections.singletonList("TK/Finished/"));
        TkOpenYouTubeSource source = new TkOpenYouTubeSource(settings, mock(TkOssObjectStorageService.class));
        assertEquals(ORIGIN + "/" + KEY, source.location("jiying", "provider", KEY));
        assertEquals("YOUTUBE_DIRECT_SOURCE_UNAVAILABLE", assertThrows(TkOpenApiException.class,
                () -> source.location("other", "provider", KEY)).getCode());
        assertThrows(TkOpenApiException.class, () -> source.location("jiying", "other", KEY));
        assertThrows(TkOpenApiException.class, () -> source.location("jiying", "provider", "TK/Finished2/test.mp4"));
        assertThrows(TkOpenApiException.class, () -> source.location("jiying", "provider", "TK/Finished/../test.mp4"));
        assertThrows(TkOpenApiException.class, () -> source.location("jiying", "provider", "TK/Finished/%2E%2E/test.mp4"));
        assertThrows(TkOpenApiException.class, () -> source.location("jiying", "provider", "https://invalid.test/test.mp4"));
        settings.setOrigin("https://source-media.oss-cn-beijing.aliyuncs.com.invalid.test");
        assertThrows(TkOpenApiException.class, () -> source.location("jiying", "provider", KEY));
    }

    @Test
    void verifiesExactRangeAndRejectsChangedOrUnreadableSource() throws Exception {
        HttpURLConnection response = mock(HttpURLConnection.class);
        when(response.getResponseCode()).thenReturn(206, 412, 302, 206);
        when(response.getHeaderField("Content-Range")).thenReturn("bytes 0-11/24", "bytes 1-12/24");
        when(response.getHeaderField("ETag")).thenReturn("\"" + ETAG + "\"");
        when(response.getInputStream()).thenReturn(new ByteArrayInputStream(new byte[]{0, 0, 0, 12, 'f', 't', 'y', 'p', 'm', 'p', '4', '2'}));
        TkOpenYouTubeSource.verifyProbe(response, 24, ETAG);
        assertEquals("MEDIA_SOURCE_CHANGED", assertThrows(TkOpenApiException.class,
                () -> TkOpenYouTubeSource.verifyProbe(response, 24, ETAG)).getCode());
        assertEquals("YOUTUBE_DIRECT_SOURCE_UNAVAILABLE", assertThrows(TkOpenApiException.class,
                () -> TkOpenYouTubeSource.verifyProbe(response, 24, ETAG)).getCode());
        assertEquals("MEDIA_SOURCE_CHANGED", assertThrows(TkOpenApiException.class,
                () -> TkOpenYouTubeSource.verifyProbe(response, 24, ETAG)).getCode());
        verify(response, times(1)).getInputStream();
    }

    @Test
    void replayAndConcurrentInsertReuseSameMediaButRejectChangedIdentity() {
        TkOpenYouTubeAccess access = mock(TkOpenYouTubeAccess.class);
        TkOpenYouTubeMediaMapper mapper = mock(TkOpenYouTubeMediaMapper.class);
        TkOpenYouTubeSource source = mock(TkOpenYouTubeSource.class);
        TkOssObjectStorageService storage = mock(TkOssObjectStorageService.class);
        TkOpenYouTubeMediaService service = new TkOpenYouTubeMediaService(access, mapper,
                mock(TkLocalUploadStorageService.class), new TkGenerationProperties(), storage, source);
        when(access.requireClient("youtube.publish")).thenReturn("jiying");
        when(access.workspaceId()).thenReturn("provider");
        when(source.location("jiying", "provider", KEY)).thenReturn(ORIGIN + "/" + KEY);
        Object mediaId = service.registerSource(REG, KEY, 24L, ETAG).get("mediaId");
        ArgumentCaptor<TkOpenYouTubeMediaDO> captured = ArgumentCaptor.forClass(TkOpenYouTubeMediaDO.class);
        verify(mapper).insert(captured.capture());
        TkOpenYouTubeMediaDO saved = captured.getValue();
        assertEquals(ORIGIN + "/" + KEY, saved.getFileUrl());
        when(mapper.selectByClientAndUploadId("jiying", saved.getUploadId())).thenReturn(saved, saved, null, saved);
        when(mapper.insert(any(TkOpenYouTubeMediaDO.class))).thenThrow(new DuplicateKeyException("concurrent insert"));
        assertEquals(mediaId, service.registerSource(REG, KEY, 24L, ETAG).get("mediaId"));
        assertEquals("MEDIA_SOURCE_CHANGED", assertThrows(TkOpenApiException.class,
                () -> service.registerSource(REG, KEY, 25L, ETAG)).getCode());
        assertEquals(mediaId, service.registerSource(REG, KEY, 24L, ETAG).get("mediaId"));
        verify(source, times(2)).probe(ORIGIN + "/" + KEY, KEY, 24L, ETAG);
        verifyNoInteractions(storage);
    }
}
