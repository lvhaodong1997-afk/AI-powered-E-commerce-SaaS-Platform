package cn.iocoder.yudao.module.tk.service.reference;

import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.infra.api.file.FileApi;
import cn.iocoder.yudao.module.tk.controller.admin.reference.vo.TkOpenVideoTranscriptExtractCreateReqVO;
import cn.iocoder.yudao.module.tk.controller.admin.reference.vo.TkOpenVideoTranscriptExtractRespVO;
import cn.iocoder.yudao.module.tk.controller.admin.reference.vo.TkOpenVideoTranscriptExtractSyncRespVO;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkOpenVideoTranscriptTaskDO;
import cn.iocoder.yudao.module.tk.dal.mysql.TkOpenVideoTranscriptTaskMapper;
import cn.iocoder.yudao.module.tk.framework.config.TkGenerationProperties;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;

import java.lang.reflect.Field;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TkOpenVideoTranscriptExtractServiceImplTest {

    @AfterEach
    void clearTenantContext() {
        TenantContextHolder.clear();
    }

    @Test
    void createExtractTaskStoresPublicTenantWithoutUserScope() {
        TkOpenVideoTranscriptTaskMapper mapper = mock(TkOpenVideoTranscriptTaskMapper.class);
        AtomicReference<TkOpenVideoTranscriptTaskDO> inserted = new AtomicReference<>();
        AtomicReference<Long> tenantDuringInsert = new AtomicReference<>();
        AtomicReference<Boolean> ignoreDuringInsert = new AtomicReference<>();
        doAnswer(invocation -> {
            TkOpenVideoTranscriptTaskDO task = invocation.getArgument(0);
            task.setId(99L);
            inserted.set(task);
            tenantDuringInsert.set(TenantContextHolder.getTenantId());
            ignoreDuringInsert.set(TenantContextHolder.isIgnore());
            return 1;
        }).when(mapper).insert(any(TkOpenVideoTranscriptTaskDO.class));

        TenantContextHolder.setTenantId(321L);
        TenantContextHolder.setIgnore(true);
        service(mapper, new NoopExecutorService()).createExtractTask(request());

        assertNotNull(inserted.get());
        assertEquals(0L, inserted.get().getTenantId());
        assertEquals(null, inserted.get().getCompanyId());
        assertEquals(0L, tenantDuringInsert.get());
        assertFalse(ignoreDuringInsert.get());
        assertEquals(321L, TenantContextHolder.getTenantId());
        assertTrue(TenantContextHolder.isIgnore());
    }

    @Test
    void getExtractTaskReadsOnlyPublicTenantWithoutUserScope() {
        TkOpenVideoTranscriptTaskMapper mapper = mock(TkOpenVideoTranscriptTaskMapper.class);
        TkOpenVideoTranscriptTaskDO task = TkOpenVideoTranscriptTaskDO.builder()
                .id(105L)
                .status("SUCCESS")
                .segmentsJson("[]")
                .wordsJson("[]")
                .build();
        task.setTenantId(100L);
        task.setCompanyId(200L);
        task.setCreator("7");
        AtomicReference<Long> tenantDuringSelect = new AtomicReference<>();
        AtomicReference<Boolean> ignoreDuringSelect = new AtomicReference<>();
        when(mapper.selectById(105L)).thenAnswer(invocation -> {
            tenantDuringSelect.set(TenantContextHolder.getTenantId());
            ignoreDuringSelect.set(TenantContextHolder.isIgnore());
            return task;
        });

        TenantContextHolder.setTenantId(321L);
        TenantContextHolder.setIgnore(true);
        service(mapper, new NoopExecutorService()).getExtractTask(105L);

        assertEquals(0L, tenantDuringSelect.get());
        assertFalse(ignoreDuringSelect.get());
        assertEquals(321L, TenantContextHolder.getTenantId());
        assertTrue(TenantContextHolder.isIgnore());
    }

    @Test
    void createExtractTaskRunsAsyncWorkInPublicTenantAndRestoresWorkerContext() {
        TkOpenVideoTranscriptTaskMapper mapper = mock(TkOpenVideoTranscriptTaskMapper.class);
        doAnswer(invocation -> {
            TkOpenVideoTranscriptTaskDO task = invocation.getArgument(0);
            task.setId(106L);
            return 1;
        }).when(mapper).insert(any(TkOpenVideoTranscriptTaskDO.class));
        AtomicReference<Long> tenantDuringTask = new AtomicReference<>();
        AtomicReference<Boolean> ignoreDuringTask = new AtomicReference<>();
        when(mapper.selectById(106L)).thenAnswer(invocation -> {
            tenantDuringTask.set(TenantContextHolder.getTenantId());
            ignoreDuringTask.set(TenantContextHolder.isIgnore());
            return null;
        });
        CapturingExecutorService executor = new CapturingExecutorService();

        service(mapper, executor).createExtractTask(request());
        TenantContextHolder.setTenantId(999L);
        TenantContextHolder.setIgnore(true);
        executor.runCapturedTask();

        assertEquals(0L, tenantDuringTask.get());
        assertFalse(ignoreDuringTask.get());
        assertEquals(999L, TenantContextHolder.getTenantId());
        assertTrue(TenantContextHolder.isIgnore());
    }

    @Test
    void createExtractTaskDefaultsLanguageToSimplifiedChinese() {
        TkOpenVideoTranscriptTaskMapper mapper = mock(TkOpenVideoTranscriptTaskMapper.class);
        AtomicReference<TkOpenVideoTranscriptTaskDO> inserted = new AtomicReference<>();
        doAnswer(invocation -> {
            TkOpenVideoTranscriptTaskDO task = invocation.getArgument(0);
            task.setId(100L);
            inserted.set(task);
            return 1;
        }).when(mapper).insert(any(TkOpenVideoTranscriptTaskDO.class));

        TkOpenVideoTranscriptExtractCreateReqVO request = new TkOpenVideoTranscriptExtractCreateReqVO();
        request.setSourceUrl("https://example.com/video");

        service(mapper).createExtractTask(request);

        assertEquals("zh-CN", inserted.get().getTargetLanguage());
    }

    @Test
    void usesStoredVideoWithoutRequestingBrokenPreviewUrl(@TempDir Path dir) throws Exception {
        HttpServer gateway = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicInteger requests = new AtomicInteger();
        gateway.createContext("/", exchange -> {
            requests.incrementAndGet();
            exchange.sendResponseHeaders(502, -1);
            exchange.close();
        });
        gateway.start();
        try {
            String url = "http://127.0.0.1:" + gateway.getAddress().getPort() + "/tk/reference-videos/test.mp4";
            byte[] video = {0, 0, 0, 24, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm'};
            FileApi storage = mock(FileApi.class);
            when(storage.getFileContentByUrl(url)).thenReturn(video);
            TkOpenVideoTranscriptExtractServiceImpl service = service(mock(TkOpenVideoTranscriptTaskMapper.class));
            ReflectionTestUtils.setField(service, "fileApi", storage);
            ReflectionTestUtils.setField(service, "generationProperties", new TkGenerationProperties());
            Path target = dir.resolve("source-video.mp4");

            ReflectionTestUtils.invokeMethod(service, "download", url, target.toFile());

            assertArrayEquals(video, Files.readAllBytes(target));
            assertEquals(0, requests.get());
        } finally {
            gateway.stop(0);
        }
    }

    @Test
    void fallsBackToHttpWhenStoredVideoIsUnavailable(@TempDir Path dir) throws Exception {
        byte[] video = {0, 0, 0, 24, 'f', 't', 'y', 'p', 'm', 'p', '4', '2'};
        HttpServer gateway = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        gateway.createContext("/video.mp4", exchange -> {
            exchange.sendResponseHeaders(200, video.length);
            exchange.getResponseBody().write(video);
            exchange.close();
        });
        gateway.start();
        try {
            String url = "http://127.0.0.1:" + gateway.getAddress().getPort() + "/video.mp4";
            FileApi storage = mock(FileApi.class);
            when(storage.getFileContentByUrl(url)).thenReturn(null).thenThrow(new IllegalStateException("unavailable"));
            TkOpenVideoTranscriptExtractServiceImpl service = service(mock(TkOpenVideoTranscriptTaskMapper.class));
            ReflectionTestUtils.setField(service, "fileApi", storage);
            ReflectionTestUtils.setField(service, "generationProperties", new TkGenerationProperties());

            for (String filename : List.of("missing.mp4", "unavailable.mp4")) {
                Path target = dir.resolve(filename);
                ReflectionTestUtils.invokeMethod(service, "download", url, target.toFile());
                assertArrayEquals(video, Files.readAllBytes(target));
            }
        } finally {
            gateway.stop(0);
        }
    }

    @Test
    void runExtractTaskAllowsNineHundredSecondVideoThroughDurationCheck() {
        TkOpenVideoTranscriptTaskMapper mapper = mock(TkOpenVideoTranscriptTaskMapper.class);
        TkOpenVideoTranscriptTaskDO task = TkOpenVideoTranscriptTaskDO.builder()
                .id(109L)
                .sourceUrl("https://example.com/video")
                .build();
        AtomicReference<TkOpenVideoTranscriptTaskDO> lastUpdate = new AtomicReference<>();
        when(mapper.selectById(109L)).thenReturn(task);
        when(mapper.updateById(any(TkOpenVideoTranscriptTaskDO.class))).thenAnswer(invocation -> {
            lastUpdate.set(invocation.getArgument(0));
            return 1;
        });

        TkReferenceVideoContentService contentService = mock(TkReferenceVideoContentService.class);
        when(contentService.analyze(task.getSourceUrl())).thenReturn(new TkReferenceVideoContent(
                task.getSourceUrl(), null, null, 900L, "720x1280", new ArrayList<>()));

        TkOpenVideoTranscriptExtractServiceImpl service = service(mapper, new NoopExecutorService());
        ReflectionTestUtils.setField(service, "referenceVideoContentService", contentService);
        ReflectionTestUtils.setField(service, "generationProperties", new TkGenerationProperties());

        ReflectionTestUtils.invokeMethod(service, "runExtractTask", 109L);

        assertEquals("文件 URL 不是可下载的 HTTP 地址：null", lastUpdate.get().getFailReason());
    }

    @Test
    void runExtractTaskRejectsVideoAboveNineHundredSeconds() {
        TkOpenVideoTranscriptTaskMapper mapper = mock(TkOpenVideoTranscriptTaskMapper.class);
        TkOpenVideoTranscriptTaskDO task = TkOpenVideoTranscriptTaskDO.builder()
                .id(110L)
                .sourceUrl("https://example.com/video")
                .build();
        AtomicReference<TkOpenVideoTranscriptTaskDO> lastUpdate = new AtomicReference<>();
        when(mapper.selectById(110L)).thenReturn(task);
        when(mapper.updateById(any(TkOpenVideoTranscriptTaskDO.class))).thenAnswer(invocation -> {
            lastUpdate.set(invocation.getArgument(0));
            return 1;
        });

        TkReferenceVideoContentService contentService = mock(TkReferenceVideoContentService.class);
        when(contentService.analyze(task.getSourceUrl())).thenReturn(new TkReferenceVideoContent(
                task.getSourceUrl(), "https://example.com/video.mp4", null, 901L, "720x1280", new ArrayList<>()));

        TkOpenVideoTranscriptExtractServiceImpl service = service(mapper, new NoopExecutorService());
        ReflectionTestUtils.setField(service, "referenceVideoContentService", contentService);
        ReflectionTestUtils.setField(service, "generationProperties", new TkGenerationProperties());

        ReflectionTestUtils.invokeMethod(service, "runExtractTask", 110L);

        assertEquals("视频时长超过 900 秒，已拒绝提取", lastUpdate.get().getFailReason());
    }

    @Test
    void getExtractTaskPrefersVerifiedTranscriptAndTimelineWithoutChangingTiming() {
        TkOpenVideoTranscriptTaskMapper mapper = mock(TkOpenVideoTranscriptTaskMapper.class);
        when(mapper.selectById(104L)).thenReturn(TkOpenVideoTranscriptTaskDO.builder()
                .id(104L)
                .status("SUCCESS")
                .targetLanguage("zh-CN")
                .transcriptText("B L G 首 發")
                .segmentsJson("[{\"text\":\"團隊 回歸\",\"start\":0.1,\"end\":1.2}]")
                .wordsJson("[{\"text\":\"回 歸\",\"start\":0.1,\"end\":0.8}]")
                .verifiedTranscriptText("校验后的文案")
                .verifiedSegmentsJson("[{\"text\":\"團隊 回歸\",\"start\":0.1,\"end\":1.2}]")
                .textVerifyStatus("SUCCESS")
                .textVerifyModel("deepseek-v4-flash")
                .build());

        TkOpenVideoTranscriptExtractRespVO result = service(mapper).getExtractTask(104L);

        assertEquals("校验后的文案", result.getTranscriptText());
        assertEquals("团队回归", result.getSegments().get(0).get("text"));
        assertEquals(0.1D, result.getSegments().get(0).get("start"));
        assertEquals("回归", result.getWords().get(0).get("text"));
        assertEquals(0.8D, result.getWords().get(0).get("end"));
        assertEquals("校验后的文案", result.getVerifiedTranscriptText());
        assertEquals("团队回归", result.getVerifiedSegments().get(0).get("text"));
        assertEquals(0.1D, result.getVerifiedSegments().get(0).get("start"));
        assertEquals("SUCCESS", result.getTextVerifyStatus());
        assertEquals("deepseek-v4-flash", result.getTextVerifyModel());
    }

    @Test
    void getExtractTaskDoesNotExposeRawTranscriptWhileTextVerificationIsProcessing() {
        TkOpenVideoTranscriptTaskMapper mapper = mock(TkOpenVideoTranscriptTaskMapper.class);
        when(mapper.selectById(107L)).thenReturn(TkOpenVideoTranscriptTaskDO.builder()
                .id(107L)
                .status("PROCESSING")
                .transcriptText("无标点的原始文案")
                .segmentsJson("[{\"text\":\"原始片段\",\"start\":0.1,\"end\":1.2}]")
                .wordsJson("[{\"text\":\"原始\",\"start\":0.1,\"end\":0.5}]")
                .textVerifyStatus("PROCESSING")
                .build());

        TkOpenVideoTranscriptExtractRespVO result = service(mapper).getExtractTask(107L);

        assertEquals(null, result.getTranscriptText());
        assertEquals("原始片段", result.getSegments().get(0).get("text"));
        assertEquals("原始", result.getWords().get(0).get("text"));
        assertEquals(null, result.getVerifiedTranscriptText());
        assertEquals("PROCESSING", result.getTextVerifyStatus());
    }

    @Test
    void persistAsrResultStoresVerifiedTextAndKeepsOriginalTimeline() {
        TkOpenVideoTranscriptTaskMapper mapper = mock(TkOpenVideoTranscriptTaskMapper.class);
        TkTranscriptTextVerifyService verifier = mock(TkTranscriptTextVerifyService.class);
        List<TkOpenVideoTranscriptTaskDO> updates = new ArrayList<>();
        AtomicReference<TkOpenVideoTranscriptTaskDO> lastUpdate = new AtomicReference<>();
        when(mapper.updateById(any(TkOpenVideoTranscriptTaskDO.class))).thenAnswer(invocation -> {
            TkOpenVideoTranscriptTaskDO update = invocation.getArgument(0);
            updates.add(update);
            lastUpdate.set(update);
            return 1;
        });
        String originalSegments = "[{\"start\":1.25,\"end\":2.75,\"text\":\"原始错字\"}]";
        when(verifier.verify("原始错字"))
                .thenReturn(new TkTranscriptTextVerifyResult("校验后的文字。"));

        TkGenerationProperties properties = new TkGenerationProperties();
        properties.getTranscriptVerify().setEnabled(true);
        TkOpenVideoTranscriptExtractServiceImpl service = service(mapper, new NoopExecutorService());
        ReflectionTestUtils.setField(service, "transcriptTextVerifyService", verifier);
        ReflectionTestUtils.setField(service, "generationProperties", properties);

        ReflectionTestUtils.invokeMethod(service, "persistAsrResult", 201L, "audio-url", 2.75D,
                "原始错字", originalSegments, "[]", "small", "{\"segments\":[]}");

        assertEquals("原始错字", ReflectionTestUtils.getField(updates.get(0), "transcriptText"));
        assertEquals(originalSegments, ReflectionTestUtils.getField(updates.get(0), "segmentsJson"));
        assertEquals("PROCESSING", ReflectionTestUtils.getField(updates.get(0), "status"));
        assertEquals("校验后的文字。", ReflectionTestUtils.getField(lastUpdate.get(), "verifiedTranscriptText"));
        assertEquals(originalSegments,
                ReflectionTestUtils.getField(lastUpdate.get(), "verifiedSegmentsJson"));
        assertEquals("SUCCESS", ReflectionTestUtils.getField(lastUpdate.get(), "textVerifyStatus"));
        assertEquals("SUCCESS", ReflectionTestUtils.getField(lastUpdate.get(), "status"));
    }

    @Test
    void persistAsrResultFallsBackToOriginalWhenTextVerificationFails() {
        TkOpenVideoTranscriptTaskMapper mapper = mock(TkOpenVideoTranscriptTaskMapper.class);
        TkTranscriptTextVerifyService verifier = mock(TkTranscriptTextVerifyService.class);
        AtomicReference<TkOpenVideoTranscriptTaskDO> lastUpdate = new AtomicReference<>();
        when(mapper.updateById(any(TkOpenVideoTranscriptTaskDO.class))).thenAnswer(invocation -> {
            lastUpdate.set(invocation.getArgument(0));
            return 1;
        });
        String originalSegments = "[{\"start\":3.0,\"end\":4.0,\"text\":\"原始文案\"}]";
        when(verifier.verify("原始文案")).thenThrow(new IllegalStateException("DeepSeek unavailable"));

        TkGenerationProperties properties = new TkGenerationProperties();
        properties.getTranscriptVerify().setEnabled(true);
        TkOpenVideoTranscriptExtractServiceImpl service = service(mapper, new NoopExecutorService());
        ReflectionTestUtils.setField(service, "transcriptTextVerifyService", verifier);
        ReflectionTestUtils.setField(service, "generationProperties", properties);

        ReflectionTestUtils.invokeMethod(service, "persistAsrResult", 202L, "audio-url", 4.0D,
                "原始文案", originalSegments, "[]", "small", "{\"segments\":[]}");

        assertEquals("FAILED", ReflectionTestUtils.getField(lastUpdate.get(), "status"));
        assertEquals("", ReflectionTestUtils.getField(lastUpdate.get(), "verifiedTranscriptText"));
        assertEquals("", ReflectionTestUtils.getField(lastUpdate.get(), "verifiedSegmentsJson"));
        assertEquals("FAILED", ReflectionTestUtils.getField(lastUpdate.get(), "textVerifyStatus"));
        assertEquals("DeepSeek unavailable", ReflectionTestUtils.getField(lastUpdate.get(), "textVerifyFailReason"));
    }

    @Test
    void extractAndWaitReturnsSuccessResultWithoutTaskId() {
        TkOpenVideoTranscriptTaskMapper mapper = mock(TkOpenVideoTranscriptTaskMapper.class);
        doAnswer(invocation -> {
            TkOpenVideoTranscriptTaskDO task = invocation.getArgument(0);
            task.setId(101L);
            return 1;
        }).when(mapper).insert(any(TkOpenVideoTranscriptTaskDO.class));
        when(mapper.selectById(101L)).thenReturn(TkOpenVideoTranscriptTaskDO.builder()
                .id(101L)
                .sourceUrl("https://example.com/video")
                .targetLanguage("zh")
                .status("SUCCESS")
                .transcriptText("hello world")
                .segmentsJson("[]")
                .wordsJson("[]")
                .verifiedTranscriptText("verified hello world")
                .verifiedSegmentsJson("[]")
                .textVerifyStatus("SUCCESS")
                .asrProvider("FASTER_WHISPER")
                .asrModel("small")
                .build());

        TkOpenVideoTranscriptExtractSyncRespVO result = service(mapper).extractAndWait(request());

        assertEquals("SUCCESS", result.getStatus());
        assertEquals("verified hello world", result.getTranscriptText());
        assertEquals("verified hello world", result.getVerifiedTranscriptText());
        assertEquals("SUCCESS", result.getTextVerifyStatus());
        assertFalse(Arrays.stream(TkOpenVideoTranscriptExtractSyncRespVO.class.getDeclaredFields())
                .map(Field::getName)
                .anyMatch("taskId"::equals));
    }

    @Test
    void extractAndWaitReturnsSkippedVerificationResult() {
        TkOpenVideoTranscriptTaskMapper mapper = mock(TkOpenVideoTranscriptTaskMapper.class);
        doAnswer(invocation -> {
            TkOpenVideoTranscriptTaskDO task = invocation.getArgument(0);
            task.setId(108L);
            return 1;
        }).when(mapper).insert(any(TkOpenVideoTranscriptTaskDO.class));
        when(mapper.selectById(108L)).thenReturn(TkOpenVideoTranscriptTaskDO.builder()
                .id(108L)
                .sourceUrl("https://example.com/video")
                .status("SUCCESS")
                .verifiedTranscriptText("原始文案。")
                .verifiedSegmentsJson("[]")
                .wordsJson("[]")
                .textVerifyStatus("SKIPPED")
                .build());

        TkOpenVideoTranscriptExtractSyncRespVO result = service(mapper).extractAndWait(request());

        assertEquals("SUCCESS", result.getStatus());
        assertEquals("原始文案。", result.getTranscriptText());
        assertEquals("SKIPPED", result.getTextVerifyStatus());
    }

    @Test
    void extractAndWaitReturnsFailedWhenTaskFails() {
        TkOpenVideoTranscriptTaskMapper mapper = mock(TkOpenVideoTranscriptTaskMapper.class);
        doAnswer(invocation -> {
            TkOpenVideoTranscriptTaskDO task = invocation.getArgument(0);
            task.setId(102L);
            return 1;
        }).when(mapper).insert(any(TkOpenVideoTranscriptTaskDO.class));
        when(mapper.selectById(102L)).thenReturn(TkOpenVideoTranscriptTaskDO.builder()
                .id(102L)
                .sourceUrl("https://example.com/video")
                .status("FAILED")
                .failReason("download failed")
                .build());

        TkOpenVideoTranscriptExtractSyncRespVO result = service(mapper).extractAndWait(request());

        assertEquals("FAILED", result.getStatus());
        assertEquals("download failed", result.getFailReason());
    }

    @Test
    void extractAndWaitConvertsProcessingTimeoutToFailed() {
        TkOpenVideoTranscriptTaskMapper mapper = mock(TkOpenVideoTranscriptTaskMapper.class);
        doAnswer(invocation -> {
            TkOpenVideoTranscriptTaskDO task = invocation.getArgument(0);
            task.setId(103L);
            return 1;
        }).when(mapper).insert(any(TkOpenVideoTranscriptTaskDO.class));
        when(mapper.selectById(103L)).thenReturn(TkOpenVideoTranscriptTaskDO.builder()
                .id(103L)
                .sourceUrl("https://example.com/video")
                .status("PROCESSING")
                .build());

        TkOpenVideoTranscriptExtractSyncRespVO result = service(mapper).extractAndWait(request());

        assertEquals("FAILED", result.getStatus());
        assertEquals("视频文案提取超时，请稍后重试", result.getFailReason());
    }

    @Test
    void resolveAsrModelUsesProjectLocalModelDirectory() throws Exception {
        java.nio.file.Path modelRoot = Files.createTempDirectory("tk-asr-models");
        Files.createDirectory(modelRoot.resolve("small"));

        TkGenerationProperties.Asr asr = new TkGenerationProperties.Asr();
        asr.setModelCacheDir(modelRoot.toString());

        String resolved = service(mock(TkOpenVideoTranscriptTaskMapper.class))
                .resolveAsrModel(asr, "small");

        assertEquals(modelRoot.resolve("small").toFile().getAbsolutePath(), resolved);
    }

    @Test
    void resolveAsrModelFailsBeforeExternalCommandWhenLocalModelIsMissing() {
        TkGenerationProperties.Asr asr = new TkGenerationProperties.Asr();
        asr.setModelCacheDir("C:\\tk-project\\models");

        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> service(mock(TkOpenVideoTranscriptTaskMapper.class))
                        .resolveAsrModel(asr, "small"));

        assertTrue(failure.getMessage().contains("ASR 模型目录不存在"));
    }

    private TkOpenVideoTranscriptExtractServiceImpl service(TkOpenVideoTranscriptTaskMapper mapper) {
        return service(mapper, new NoopExecutorService());
    }

    private TkOpenVideoTranscriptExtractServiceImpl service(TkOpenVideoTranscriptTaskMapper mapper,
                                                             ExecutorService executorService) {
        TkOpenVideoTranscriptExtractServiceImpl service = new TkOpenVideoTranscriptExtractServiceImpl();
        ReflectionTestUtils.setField(service, "transcriptTaskMapper", mapper);
        ReflectionTestUtils.setField(service, "executorService", executorService);
        ReflectionTestUtils.setField(service, "syncWaitTimeoutMillis", 1L);
        ReflectionTestUtils.setField(service, "syncPollIntervalMillis", 1L);
        return service;
    }

    private TkOpenVideoTranscriptExtractCreateReqVO request() {
        TkOpenVideoTranscriptExtractCreateReqVO reqVO = new TkOpenVideoTranscriptExtractCreateReqVO();
        reqVO.setSourceUrl("https://example.com/video");
        reqVO.setTargetLanguage("zh");
        return reqVO;
    }

    private static class NoopExecutorService implements ExecutorService {

        @Override
        public void shutdown() {
        }

        @Override
        public List<Runnable> shutdownNow() {
            return java.util.Collections.emptyList();
        }

        @Override
        public boolean isShutdown() {
            return false;
        }

        @Override
        public boolean isTerminated() {
            return false;
        }

        @Override
        public boolean awaitTermination(long timeout, TimeUnit unit) {
            return true;
        }

        @Override
        public <T> java.util.concurrent.Future<T> submit(java.util.concurrent.Callable<T> task) {
            return null;
        }

        @Override
        public <T> java.util.concurrent.Future<T> submit(Runnable task, T result) {
            return null;
        }

        @Override
        public java.util.concurrent.Future<?> submit(Runnable task) {
            return null;
        }

        @Override
        public <T> List<java.util.concurrent.Future<T>> invokeAll(
                java.util.Collection<? extends java.util.concurrent.Callable<T>> tasks) {
            return java.util.Collections.emptyList();
        }

        @Override
        public <T> List<java.util.concurrent.Future<T>> invokeAll(
                java.util.Collection<? extends java.util.concurrent.Callable<T>> tasks,
                long timeout,
                TimeUnit unit) {
            return java.util.Collections.emptyList();
        }

        @Override
        public <T> T invokeAny(java.util.Collection<? extends java.util.concurrent.Callable<T>> tasks) {
            return null;
        }

        @Override
        public <T> T invokeAny(java.util.Collection<? extends java.util.concurrent.Callable<T>> tasks,
                               long timeout,
                               TimeUnit unit) {
            return null;
        }

        @Override
        public void execute(Runnable command) {
        }
    }

    private static class CapturingExecutorService extends NoopExecutorService {

        private Runnable capturedTask;

        @Override
        public void execute(Runnable command) {
            capturedTask = command;
        }

        void runCapturedTask() {
            assertNotNull(capturedTask);
            capturedTask.run();
        }
    }
}
