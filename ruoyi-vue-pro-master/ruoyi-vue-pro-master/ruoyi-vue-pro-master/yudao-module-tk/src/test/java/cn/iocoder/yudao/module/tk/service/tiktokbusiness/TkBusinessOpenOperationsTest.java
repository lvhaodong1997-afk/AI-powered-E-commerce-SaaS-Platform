package cn.iocoder.yudao.module.tk.service.tiktokbusiness;

import cn.iocoder.yudao.framework.tenant.core.context.TenantContextHolder;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.TkTiktokBusinessAuthRedirectRespVO;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.TkTiktokTtoTcmAuthRedirectRespVO;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokBusinessAccountDO;
import cn.iocoder.yudao.module.tk.framework.openapi.TkOpenApiContext;
import cn.iocoder.yudao.module.tk.framework.openapi.TkOpenApiException;
import cn.iocoder.yudao.module.tk.framework.openapi.TkOpenApiPrincipal;
import cn.iocoder.yudao.module.tk.framework.openapi.TkBusinessOpenOperation;
import cn.iocoder.yudao.module.tk.service.tiktoktcm.TkTiktokTtoTcmAuthServiceImpl;
import org.apache.ibatis.datasource.unpooled.UnpooledDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static cn.iocoder.yudao.module.tk.framework.openapi.TkBusinessOpenOperation.COMMENT;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class TkBusinessOpenOperationsTest {
    private static final String WORKSPACE = "3d0633a2-1ec4-472d-bd57-18fda010d923";
    private static final String CONNECTION = "bizconn_0123456789abcdef0123456789abcdef";
    private TkBusinessOpenOperations operations;
    private TkTiktokBusinessCenterServiceImpl center;
    private JdbcTemplate jdbc;
    private TkBusinessOpenService business;

    @BeforeEach
    void setup() {
        jdbc = new JdbcTemplate(new UnpooledDataSource("org.h2.Driver",
                "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", ""));
        jdbc.execute("CREATE TABLE tk_business_open_connection (connection_id VARCHAR(40), client_id VARCHAR(64),"
                + "workspace_id CHAR(36), tenant_id BIGINT, company_id BIGINT, account_id BIGINT, enabled TINYINT)");
        jdbc.execute("CREATE TABLE tk_business_open_action (connection_id VARCHAR(40), request_key VARCHAR(128),"
                + "request_hash CHAR(64), operation VARCHAR(32), state VARCHAR(16), PRIMARY KEY(connection_id, request_key))");
        jdbc.execute("CREATE TABLE tk_business_open_workspace (client_id VARCHAR(64), workspace_id CHAR(36),"
                + "tenant_id BIGINT, company_id BIGINT, operator_id BIGINT, enabled TINYINT, PRIMARY KEY(client_id,workspace_id))");
        jdbc.update("INSERT INTO tk_business_open_connection VALUES(?,?,?,1,2,3,1)", CONNECTION, "client", WORKSPACE);
        jdbc.update("INSERT INTO tk_business_open_workspace VALUES(?,?,1,2,5,1)", "client", WORKSPACE);
        TkBusinessSubmissionService submissions = mock(TkBusinessSubmissionService.class);
        when(submissions.account(any())).thenReturn(TkTiktokBusinessAccountDO.builder().openId("open-id").build());
        TkTiktokBusinessTokenService tokens = mock(TkTiktokBusinessTokenService.class);
        when(tokens.getValidAccessToken(3L)).thenReturn("test-token");
        center = mock(TkTiktokBusinessCenterServiceImpl.class);
        when(center.createComment(any(TkTiktokBusinessCenterServiceImpl.AccountContext.class), anyMap()))
                .thenReturn(Collections.singletonMap("data", Collections.singletonMap("comment_id", "123")));
        business = new TkBusinessOpenService(jdbc, submissions, center);
        operations = new TkBusinessOpenOperations(business, submissions,
                center, tokens, null, null, null, null, jdbc);
    }

    @Test
    void disabledOrReassignedWorkspacesDoNotGrantBoundAccountAccess() {
        String query = "workspaceId=" + WORKSPACE;
        assertEquals(1, asClient("tiktok-business.auth", () -> business.connections(query)).size());
        jdbc.update("UPDATE tk_business_open_workspace SET enabled=0");
        assertTrue(asClient("tiktok-business.auth", () -> business.connections(query)).isEmpty());
        assertEquals(404, assertThrows(TkOpenApiException.class,
                () -> write("tiktok-business.comments.write", WORKSPACE, "hello")).getHttpStatus());
        jdbc.update("UPDATE tk_business_open_workspace SET enabled=1,company_id=9");
        assertEquals(404, assertThrows(TkOpenApiException.class,
                () -> asClient("tiktok-business.auth", () -> business.authorization(query, CONNECTION))).getHttpStatus());
        jdbc.update("DELETE FROM tk_business_open_workspace");
        assertTrue(asClient("tiktok-business.auth", () -> business.connections(query)).isEmpty());
        verifyNoInteractions(center);
    }

    @Test
    void forwardsImageDimensionsForCommentsAndReplies() {
        Map<String, String> input = new HashMap<>();
        input.put("videoId", "1234");
        input.put("imageUri", "uploaded-image");
        input.put("imageWidth", "640");
        input.put("imageHeight", "480");
        asClient("tiktok-business.comments.write", () -> operations.write(WORKSPACE, CONNECTION, COMMENT, "image", input));
        verify(center).createComment(any(TkTiktokBusinessCenterServiceImpl.AccountContext.class),
                argThat(body -> Integer.valueOf(640).equals(body.get("image_width")) && Integer.valueOf(480).equals(body.get("image_height"))));
        when(center.createCommentReply(any(TkTiktokBusinessCenterServiceImpl.AccountContext.class), anyMap()))
                .thenReturn(Collections.singletonMap("data", Collections.emptyMap()));
        input.put("commentId", "1235");
        asClient("tiktok-business.comments.write", () -> operations.write(WORKSPACE, CONNECTION, TkBusinessOpenOperation.REPLY, "reply", input));
        verify(center).createCommentReply(any(TkTiktokBusinessCenterServiceImpl.AccountContext.class),
                argThat(body -> Integer.valueOf(640).equals(body.get("image_width")) && Integer.valueOf(480).equals(body.get("image_height"))));
        input.remove("imageHeight");
        assertEquals(400, assertThrows(TkOpenApiException.class, () -> asClient("tiktok-business.comments.write",
                () -> operations.write(WORKSPACE, CONNECTION, COMMENT, "invalid-image", input))).getHttpStatus());
    }

    @Test
    void rejectsUnsupportedCampaignPageSizeBeforeBrandLookup() {
        assertEquals(400, assertThrows(TkOpenApiException.class, () -> asClient("tiktok-business.tto.read",
                () -> operations.read(WORKSPACE, CONNECTION, TkBusinessOpenOperation.CAMPAIGNS,
                        Collections.singletonMap("pageSize", "6")))).getHttpStatus());
    }

    private static <T> T asClient(String permissions, Supplier<T> call) {
        return TkOpenApiContext.call(new TkOpenApiPrincipal("client", "Client", permissions), "test-request", call::get);
    }

    @Test
    void createsBothOAuthUrlsUsingApprovedTenantConfiguration() {
        jdbc.execute("CREATE TABLE tk_business_open_auth_session (session_id VARCHAR(40), client_id VARCHAR(64),"
                + "workspace_id CHAR(36), tenant_id BIGINT, company_id BIGINT, kind VARCHAR(12), provider_state CHAR(32))");
        TkTiktokBusinessAuthServiceImpl organic = mock(TkTiktokBusinessAuthServiceImpl.class);
        TkTiktokTtoTcmAuthServiceImpl brand = mock(TkTiktokTtoTcmAuthServiceImpl.class);
        when(organic.createRedirectForApprovedWorkspace(1L, 2L, 5L)).thenAnswer(call -> {
            assertEquals(Long.valueOf(1), TenantContextHolder.getTenantId());
            TkTiktokBusinessAuthRedirectRespVO session = new TkTiktokBusinessAuthRedirectRespVO();
            session.setState("organic-state");
            session.setAuthorizeUrl("https://www.tiktok.com/");
            return session;
        });
        when(brand.createRedirectForApprovedWorkspace(1L, 2L, 5L)).thenAnswer(call -> {
            assertEquals(Long.valueOf(1), TenantContextHolder.getTenantId());
            TkTiktokTtoTcmAuthRedirectRespVO session = new TkTiktokTtoTcmAuthRedirectRespVO();
            session.setState("brand-state");
            session.setAuthorizeUrl("https://ads.tiktok.com/");
            return session;
        });
        TkBusinessOpenAuthorization auth = new TkBusinessOpenAuthorization(jdbc, organic, brand, null, null);
        String query = "workspaceId=" + WORKSPACE;
        assertEquals("WAITING", asClient("tiktok-business.manage", () -> auth.start(query, "ORGANIC")).getState());
        assertEquals("WAITING", asClient("tiktok-business.manage", () -> auth.start(query, "BRAND_TCM")).getState());
        jdbc.update("UPDATE tk_business_open_workspace SET operator_id=0");
        assertEquals(404, assertThrows(TkOpenApiException.class,
                () -> asClient("tiktok-business.manage", () -> auth.start(query, "ORGANIC"))).getHttpStatus());
    }

    @Test
    void rejectsWrongScopeAndUnboundWorkspaceBeforeProvider() {
        assertEquals(403, assertThrows(TkOpenApiException.class,
                () -> write("tiktok-business.publish", WORKSPACE, "hello")).getHttpStatus());
        assertEquals(404, assertThrows(TkOpenApiException.class,
                () -> write("tiktok-business.comments.write", UUID.randomUUID().toString(), "hello")).getHttpStatus());
        verifyNoInteractions(center);
    }

    @Test
    void replaysWithoutRepeatingCommentAndRejectsChangedInput() {
        assertEquals("SUCCEEDED", write("tiktok-business.comments.write", WORKSPACE, "hello").get("state"));
        assertEquals("SUCCEEDED", write("tiktok-business.comments.write", WORKSPACE, "hello").get("state"));
        assertEquals(409, assertThrows(TkOpenApiException.class,
                () -> write("tiktok-business.comments.write", WORKSPACE, "changed")).getHttpStatus());
        verify(center, times(1)).createComment(any(TkTiktokBusinessCenterServiceImpl.AccountContext.class), anyMap());
    }

    private Map<?, ?> write(String permissions, String workspace, String text) {
        Map<String, String> fields = new HashMap<>();
        fields.put("videoId", "1234");
        fields.put("text", text);
        return (Map<?, ?>) TkOpenApiContext.call(new TkOpenApiPrincipal("client", "Client", permissions), "test-request",
                () -> operations.write(workspace, CONNECTION, COMMENT, "comment-key", fields));
    }
}
