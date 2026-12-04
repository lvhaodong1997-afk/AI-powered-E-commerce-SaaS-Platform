package cn.iocoder.yudao.module.tk.service.tiktokbusiness;

import cn.iocoder.yudao.module.tk.controller.open.business.TkBusinessVideoUploadController;
import cn.iocoder.yudao.module.tk.framework.openapi.TkOpenApiContext;
import cn.iocoder.yudao.module.tk.framework.openapi.TkOpenApiException;
import cn.iocoder.yudao.module.tk.framework.openapi.TkOpenApiIds;
import cn.iocoder.yudao.module.tk.framework.openapi.TkOpenApiPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TkBusinessVideoUploadServiceTest {
    private static final long FILE_SIZE = 1024;
    private JdbcTemplate db;
    private TkBusinessVideoUploadService service;
    private Runnable afterUploadRead;

    @BeforeEach
    void setUp() {
        DriverManagerDataSource source = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        db = new JdbcTemplate(source) {
            @Override
            public int update(String sql, Object... args) {
                // H2 requires a quoted interval literal even in MySQL mode.
                return super.update(sql.replace("INTERVAL 24 HOUR", "INTERVAL '24' HOUR"), args);
            }

            @Override
            public <T> List<T> query(String sql, RowMapper<T> mapper, Object... args) {
                List<T> rows = super.query(sql, mapper, args);
                if (afterUploadRead != null && sql.startsWith("SELECT id,file_size,media_id,expires_at FROM tk_business_video_upload")) {
                    Runnable action = afterUploadRead;
                    afterUploadRead = null;
                    action.run();
                }
                return rows;
            }
        };
        db.execute("CREATE TABLE tk_open_api_client (id BIGINT PRIMARY KEY, client_id VARCHAR(64) UNIQUE, deleted TINYINT, status TINYINT)");
        db.execute("CREATE TABLE tk_business_open_connection (connection_id VARCHAR(40) PRIMARY KEY, client_id VARCHAR(64),"
                + " workspace_id CHAR(36), tenant_id BIGINT, company_id BIGINT, account_id BIGINT, enabled TINYINT)");
        db.execute("CREATE TABLE tk_business_video_upload (id VARCHAR(48) PRIMARY KEY, client_id VARCHAR(64) NOT NULL,"
                + " connection_id VARCHAR(40) NOT NULL, upload_key VARCHAR(64) NOT NULL, file_size BIGINT NOT NULL,"
                + " media_id VARCHAR(48), expires_at DATETIME NOT NULL, UNIQUE(client_id, connection_id, upload_key))");
        db.update("INSERT INTO tk_open_api_client VALUES (1,'alpha',0,0),(2,'beta',0,0)");
        db.update("INSERT INTO tk_business_open_connection VALUES ('alpha-1','alpha','relay-v2',-1,-1,1,1),"
                + " ('alpha-2','alpha','relay-v2',-1,-1,2,1),('beta-1','beta','relay-v2',-2,-2,3,1)");
        service = new TkBusinessVideoUploadService(db, new TransactionTemplate(new DataSourceTransactionManager(source)),
                new TkBusinessOpenService(db, null, null), null);
    }

    @Test
    void expiredUnfinishedUploadFreesSlotBeforeCleanup() {
        seedActiveUploads(3);
        seedUpload(4, Instant.now().minusSeconds(3600), null);
        seedUpload(5, Instant.now().plusSeconds(3600), "bizmedia_completed");

        assertError(410, "BUSINESS_VIDEO_UPLOAD_EXPIRED", () -> start("alpha", "alpha-1", 4));
        assertError(410, "BUSINESS_VIDEO_UPLOAD_EXPIRED", () -> status("alpha", "alpha-1", 4));
        TkBusinessVideoUploadService.View started = start("alpha", "alpha-1", 6);
        assertEquals("UPLOADING", started.getState());
        assertError(410, "BUSINESS_VIDEO_UPLOAD_EXPIRED", () -> status("alpha", "alpha-1", 4));

        service.reapExpired();
        assertError(404, "BUSINESS_RESOURCE_NOT_FOUND", () -> status("alpha", "alpha-1", 4));
        assertEquals(started.getUploadId(), status("alpha", "alpha-1", 6).getUploadId());
    }

    @Test
    void capSpansClientConnectionsWithoutBlockingExistingKeyReplay() {
        seedActiveUploads(4);

        assertEquals(status("alpha", "alpha-1", 1).getUploadId(), start("alpha", "alpha-1", 1).getUploadId());
        assertError(429, "BUSINESS_VIDEO_UPLOAD_CAPACITY", () -> start("alpha", "alpha-2", 5));
    }

    @Test
    void otherClientsHaveSeparateCapacityAndCannotAccessUploads() {
        seedActiveUploads(4);

        assertError(404, "BUSINESS_RESOURCE_NOT_FOUND", () -> status("alpha", "alpha-2", 1));
        assertError(404, "BUSINESS_RESOURCE_NOT_FOUND", () -> status("beta", "alpha-1", 1));
        assertEquals("UPLOADING", start("beta", "beta-1", 1).getState());
    }

    @Test
    void deleteReturnsFalseForReadyAndLeavesMediaAvailable() {
        seedUpload(1, Instant.now().plusSeconds(3600), "bizmedia_completed");

        assertFalse(delete(1));
        assertEquals("bizmedia_completed", status("alpha", "alpha-1", 1).getMediaId());
    }

    @Test
    void deleteReturnsFalseIfCompletionCommitsAfterTheInitialLookup() {
        seedActiveUploads(1);
        afterUploadRead = () -> db.update("UPDATE tk_business_video_upload SET media_id=? WHERE upload_key=?",
                "bizmedia_completed", key(1));

        assertFalse(delete(1));
        assertEquals("bizmedia_completed", status("alpha", "alpha-1", 1).getMediaId());
    }

    @Test
    void deleteReturnsTrueForRemovalAndAlreadyAbsentSession() {
        seedActiveUploads(1);

        assertTrue(delete(1));
        assertError(404, "BUSINESS_RESOURCE_NOT_FOUND", () -> status("alpha", "alpha-1", 1));
        assertTrue(delete(1));
    }

    @Test
    void concurrentStartsAcrossConnectionsCanReserveOnlyOneRemainingSlot() throws Exception {
        seedActiveUploads(3);
        ExecutorService workers = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        try {
            Future<Integer> first = workers.submit(() -> reserveTogether("alpha-1", 4, ready, go));
            Future<Integer> second = workers.submit(() -> reserveTogether("alpha-2", 5, ready, go));
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            go.countDown();
            int firstStatus = first.get(5, TimeUnit.SECONDS);
            int secondStatus = second.get(5, TimeUnit.SECONDS);
            assertEquals(200, Math.min(firstStatus, secondStatus));
            assertEquals(429, Math.max(firstStatus, secondStatus));
        } finally {
            workers.shutdownNow();
        }
    }

    private int reserveTogether(String connection, int key, CountDownLatch ready, CountDownLatch go)
            throws InterruptedException {
        ready.countDown();
        assertTrue(go.await(5, TimeUnit.SECONDS));
        try {
            start("alpha", connection, key);
            return 200;
        } catch (TkOpenApiException ex) {
            assertEquals("BUSINESS_VIDEO_UPLOAD_CAPACITY", ex.getCode());
            return ex.getHttpStatus();
        }
    }

    private void seedActiveUploads(int count) {
        for (int i = 1; i <= count; i++) {
            seedUpload(i, Instant.now().plusSeconds(3600), null);
        }
    }

    private void seedUpload(int key, Instant expiresAt, String mediaId) {
        db.update("INSERT INTO tk_business_video_upload VALUES (?,'alpha','alpha-1',?,?,?,?)",
                TkOpenApiIds.next("bizupload"), key(key), FILE_SIZE, mediaId, Timestamp.from(expiresAt));
    }

    private TkBusinessVideoUploadService.View start(String client, String connection, int key) {
        return asClient(client, () -> service.start(null, connection, key(key), FILE_SIZE));
    }

    private TkBusinessVideoUploadService.View status(String client, String connection, int key) {
        return asClient(client, () -> service.status(null, connection, key(key)));
    }

    private boolean delete(int key) {
        TkBusinessVideoUploadController controller = new TkBusinessVideoUploadController(service);
        return asClient("alpha", () -> controller.cancel("alpha-1", key(key), new MockHttpServletRequest()).getData());
    }

    private static String key(int key) {
        return String.format("%064x", key);
    }

    private static <T> T asClient(String client, Supplier<T> action) {
        TkOpenApiContext.set(new TkOpenApiPrincipal(client, "test", "tiktok-business.publish"), "test", true);
        try {
            return action.get();
        } finally {
            TkOpenApiContext.clear();
        }
    }

    private static void assertError(int status, String code, Supplier<?> action) {
        TkOpenApiException ex = assertThrows(TkOpenApiException.class, action::get);
        assertEquals(status, ex.getHttpStatus());
        assertEquals(code, ex.getCode());
    }
}
