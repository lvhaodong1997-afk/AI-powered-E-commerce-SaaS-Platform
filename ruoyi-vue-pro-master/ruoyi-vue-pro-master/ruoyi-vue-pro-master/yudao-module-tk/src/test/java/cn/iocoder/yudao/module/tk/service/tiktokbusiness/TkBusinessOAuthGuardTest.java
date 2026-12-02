package cn.iocoder.yudao.module.tk.service.tiktokbusiness;

import cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkBusinessOAuthGuard.Kind;
import cn.iocoder.yudao.module.tk.framework.openapi.TkOpenApiContext;
import cn.iocoder.yudao.module.tk.framework.openapi.TkOpenApiException;
import cn.iocoder.yudao.module.tk.framework.openapi.TkOpenApiPrincipal;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class TkBusinessOAuthGuardTest {
    private JdbcTemplate jdbc;
    private TkBusinessOAuthGuard guard;
    private TransactionTemplate transactions;

    @BeforeEach
    void setup() {
        UnpooledDataSource ds = new UnpooledDataSource("org.h2.Driver", "jdbc:h2:mem:" + UUID.randomUUID()
                + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        jdbc = new JdbcTemplate(ds);
        guard = new TkBusinessOAuthGuard(jdbc);
        transactions = new TransactionTemplate(new DataSourceTransactionManager(ds));
        jdbc.execute("CREATE TABLE tk_business_open_workspace (client_id VARCHAR(20),workspace_id VARCHAR(20),"
                + "tenant_id BIGINT,company_id BIGINT,operator_id BIGINT,enabled TINYINT)");
        jdbc.execute("CREATE TABLE tk_business_open_auth_session (client_id VARCHAR(20),workspace_id VARCHAR(20),"
                + "session_id VARCHAR(40),"
                + "tenant_id BIGINT,company_id BIGINT,kind VARCHAR(12),provider_state VARCHAR(32))");
        for (String table : new String[]{"tk_tiktok_business_auth_session", "tk_tiktok_tto_tcm_auth_session"}) {
            jdbc.execute("CREATE TABLE " + table + " (id BIGINT PRIMARY KEY,tenant_id BIGINT,company_id BIGINT,"
                    + "deleted TINYINT,status VARCHAR(20),expire_time TIMESTAMP)");
            jdbc.update("INSERT INTO " + table + " VALUES(1,2,3,0,'WAITING',?)", Timestamp.from(Instant.now().plusSeconds(300)));
        }
    }

    @Test
    void relayBindsBothKindsWithoutWorkspaceAndRejectsOtherClients() {
        jdbc.execute("CREATE TABLE tk_open_api_client (id BIGINT PRIMARY KEY,client_id VARCHAR(20),deleted TINYINT,status TINYINT)");
        jdbc.update("INSERT INTO tk_open_api_client VALUES (1,'alpha',0,0),(2,'beta',0,0)");
        jdbc.execute("CREATE TABLE tk_business_open_connection (connection_id VARCHAR(48) PRIMARY KEY,client_id VARCHAR(20),"
                + "workspace_id VARCHAR(20),tenant_id BIGINT,company_id BIGINT,account_id BIGINT,enabled TINYINT DEFAULT 1,"
                + "UNIQUE(client_id,workspace_id,account_id))");
        jdbc.execute("CREATE TABLE tk_business_relay_brand (connection_id VARCHAR(48) PRIMARY KEY,client_id VARCHAR(20),"
                + "partition_id BIGINT,account_id BIGINT,UNIQUE(client_id,partition_id,account_id))");
        jdbc.execute("CREATE TABLE tk_business_relay_auth_result (session_id VARCHAR(40) PRIMARY KEY,connection_id VARCHAR(48))");
        for (Kind kind : Kind.values()) {
            jdbc.update("INSERT INTO tk_business_open_auth_session VALUES ('alpha','relay-v2',?,-1,-1,?,'state')", kind.name(), kind.name());
            assertThrows(IllegalStateException.class, () -> guard.persist(kind, TkBusinessOAuthGuard.RELAY_REDIRECT,
                    "state", -2L, -2L, null, () -> fail("must not save")));
            transactions.executeWithoutResult(tx -> guard.persist(kind, TkBusinessOAuthGuard.RELAY_REDIRECT, "state", -1L, -1L,
                    null, () -> guard.bindRelay(kind, TkBusinessOAuthGuard.RELAY_REDIRECT, "state", -1L, -1L, 10L)));
        }
        String id = jdbc.queryForObject("SELECT connection_id FROM tk_business_relay_auth_result WHERE session_id='ORGANIC'", String.class);
        assertTrue(id.startsWith("bizconn_"));
        assertTrue(jdbc.queryForObject("SELECT connection_id FROM tk_business_relay_auth_result WHERE session_id='BRAND_TCM'", String.class)
                .startsWith("bizbrand_"));
        TkBusinessOpenService service = new TkBusinessOpenService(jdbc, null, null);
        try {
            TkOpenApiContext.set(new TkOpenApiPrincipal("alpha", "test", "*"), "test", true);
            assertEquals(10, service.connection(TkBusinessOpenService.scope(null, "auth"), id).account);
            assertThrows(TkOpenApiException.class, () -> TkBusinessOpenService.scope("workspaceId=anything", "auth"));
            TkOpenApiContext.set(new TkOpenApiPrincipal("beta", "test", "*"), "test", true);
            assertThrows(TkOpenApiException.class, () -> service.connection(TkBusinessOpenService.scope(null, "auth"), id));
        } finally {
            TkOpenApiContext.clear();
        }
    }

    @Test
    void eachCallbackCanClaimItsUnexpiredSessionOnlyOnce() {
        for (Kind kind : Kind.values()) {
            assertFalse(guard.claim(kind, 1L, 2L, 4L));
            assertTrue(guard.claim(kind, 1L, 2L, 3L));
            assertFalse(guard.claim(kind, 1L, 2L, 3L));
        }
    }

    @Test
    void onlyCurrentApprovedWorkspaceCanSaveExternalOAuthCredentials() {
        AtomicInteger saves = new AtomicInteger();
        for (Kind kind : Kind.values()) {
            jdbc.update("DELETE FROM tk_business_open_workspace");
            jdbc.update("INSERT INTO tk_business_open_auth_session VALUES('client','workspace',NULL,2,3,?,'state')", kind.name());
            Runnable callback = () -> guard.persist(kind, TkBusinessOAuthGuard.OPEN_REDIRECT, "state", 2L, 3L, 4L,
                    saves::incrementAndGet);
            assertThrows(IllegalStateException.class, callback::run);
            jdbc.update("INSERT INTO tk_business_open_workspace VALUES('client','workspace',2,3,4,1)");
            transactions.executeWithoutResult(status -> callback.run());
            jdbc.update("UPDATE tk_business_open_workspace SET enabled=0");
            assertThrows(IllegalStateException.class, callback::run);
            jdbc.update("UPDATE tk_business_open_workspace SET enabled=1,company_id=5");
            assertThrows(IllegalStateException.class, callback::run);
            guard.persist(kind, "REDIRECT", "admin-state", 2L, 3L, 4L, saves::incrementAndGet);
        }
        assertEquals(4, saves.get());
        assertThrows(IllegalStateException.class, () -> TkBusinessOAuthGuard.requireOwner(2L, 3L, 2L, 5L));
        assertThrows(IllegalStateException.class, () -> TkBusinessOAuthGuard.requireOwner(2L, 3L, 7L, 3L));
        assertDoesNotThrow(() -> TkBusinessOAuthGuard.requireOwner(2L, 3L, 2L, 3L));
    }
}
