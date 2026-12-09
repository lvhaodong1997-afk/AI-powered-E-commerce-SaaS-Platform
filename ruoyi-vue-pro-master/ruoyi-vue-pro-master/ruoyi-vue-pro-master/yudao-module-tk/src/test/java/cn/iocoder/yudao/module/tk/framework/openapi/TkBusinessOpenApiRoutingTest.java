package cn.iocoder.yudao.module.tk.framework.openapi;

import cn.iocoder.yudao.module.tk.controller.open.business.TkOpenTiktokBusinessOperationsController;
import cn.iocoder.yudao.module.tk.controller.open.business.TkOpenTiktokBusinessController;
import cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkBusinessOpenService;
import cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkBusinessOpenAuthorization;
import cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkBusinessOpenOperations;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class TkBusinessOpenApiRoutingTest {
    @Test
    void directVideoRegistrationUsesTheSignedBusinessPublishRoute() throws Exception {
        String path = "/admin-api/tk/open/v2/tiktok-business/media/bizconn_0123456789abcdef0123456789abcdef/video-url";
        TkOpenApiAuthenticationFilter filter = new TkOpenApiAuthenticationFilter(null, null, 8388608);
        assertFalse(filter.shouldNotFilter(new MockHttpServletRequest("POST", path)));
        assertEquals("tiktok-business.publish", ReflectionTestUtils.invokeMethod(filter, "requiredPermission", path));
        MockMvcBuilders.standaloneSetup(new TkOpenTiktokBusinessController(mock(TkBusinessOpenService.class),
                mock(TkBusinessOpenAuthorization.class))).build().perform(post(path).contentType(MediaType.APPLICATION_JSON)
                .content("{}")).andExpect(status().isOk());
    }
    @Test
    void relayAuthorizationAndPublishingAreSigned() {
        TkOpenApiAuthenticationFilter filter = new TkOpenApiAuthenticationFilter(null, null, 8388608);
        String root = "/admin-api/tk/open/v2/tiktok-business/";
        assertFalse(filter.shouldNotFilter(new MockHttpServletRequest("POST", root + "auth/sessions")));
        assertFalse(filter.shouldNotFilter(new MockHttpServletRequest("GET", root + "auth/sessions/bizauth_test")));
        assertEquals("tiktok-business.manage",
                ReflectionTestUtils.invokeMethod(filter, "requiredPermission", root + "auth/sessions"));
        assertEquals("tiktok-business.publish",
                ReflectionTestUtils.invokeMethod(filter, "requiredPermission", root + "publish/tasks"));
    }

    @Test
    void allBusinessRoutesRequireBusinessPermissionAndHmac() {
        TkOpenApiAuthenticationFilter filter = new TkOpenApiAuthenticationFilter(null, null, 8388608);
        String root = "/admin-api/tk/open/v1/tiktok-business/";
        assertFalse(filter.shouldNotFilter(new MockHttpServletRequest("POST", root + "publish/tasks")));
        assertFalse(filter.shouldNotFilter(new MockHttpServletRequest("GET", root + "connections")));
        assertEquals("tiktok-business.auth", ReflectionTestUtils.invokeMethod(filter, "requiredPermission", root + "connections"));
        assertEquals("tiktok-business.publish", ReflectionTestUtils.invokeMethod(filter, "requiredPermission", root + "publish/tasks"));
    }

    @Test
    void workspaceOperationsUseDedicatedPermissions() {
        TkOpenApiAuthenticationFilter filter = new TkOpenApiAuthenticationFilter(null, null, 8388608);
        String root = "/admin-api/tk/open/v1/tiktok-business/connections/bizconn_0123456789abcdef0123456789abcdef/";
        for (String[] item : new String[][] {
                {"profile", "read"}, {"videos", "read"}, {"comments/list", "comments.read"},
                {"comments/reply", "comments.write"}, {"spark/status", "spark.read"},
                {"spark/authorize", "spark.write"}, {"tto/join", "tto.write"},
                {"publish/history", "publish"}, {"disconnect", "manage"}
        }) {
            assertFalse(filter.shouldNotFilter(new MockHttpServletRequest("POST", root + item[0])));
            assertEquals("tiktok-business." + item[1],
                    ReflectionTestUtils.invokeMethod(filter, "requiredPermission", root + item[0]));
        }
    }

    @Test
    void everyDeclaredOperationHasAMatchingMvcRoute() throws Exception {
        org.springframework.test.web.servlet.MockMvc mvc = MockMvcBuilders.standaloneSetup(
                new TkOpenTiktokBusinessOperationsController(mock(TkBusinessOpenOperations.class))).build();
        String root = "/admin-api/tk/open/v1/tiktok-business/connections/bizconn_0123456789abcdef0123456789abcdef/";
        for (TkBusinessOpenOperation op : TkBusinessOpenOperation.values()) {
            if (op == TkBusinessOpenOperation.JOIN_STATUS) continue;
            String path = root + op.path;
            MockHttpServletRequestBuilder req;
            if (op == TkBusinessOpenOperation.COMMENT_IMAGE) {
                req = post(path).contentType(MediaType.APPLICATION_OCTET_STREAM).content(new byte[]{1});
            } else if (op.write || op == TkBusinessOpenOperation.LINK_REQUESTS) {
                req = post(path).contentType(MediaType.APPLICATION_JSON).content("{}");
            } else {
                req = get(path);
            }
            mvc.perform(req.param("workspaceId", "3d0633a2-1ec4-472d-bd57-18fda010d923")
                    .header("Idempotency-Key", "route-test")).andExpect(status().isOk());
            String relayPath = path.replace("/open/v1/", "/open/v2/");
            if (op == TkBusinessOpenOperation.COMMENT_IMAGE) {
                req = post(relayPath).contentType(MediaType.APPLICATION_OCTET_STREAM).content(new byte[]{1});
            } else if (op.write || op == TkBusinessOpenOperation.LINK_REQUESTS) {
                req = post(relayPath).contentType(MediaType.APPLICATION_JSON).content("{}");
            } else {
                req = get(relayPath);
            }
            TkOpenApiContext.set(new TkOpenApiPrincipal("client", "test", "*"), "test", true);
            try {
                mvc.perform(req.header("Idempotency-Key", "route-test")).andExpect(status().isOk());
            } finally {
                TkOpenApiContext.clear();
            }
        }
    }

    @Test
    void joinStatusIsASignedReadOnlyRelayOperation() throws Exception {
        String path = "/admin-api/tk/open/v2/tiktok-business/connections/bizconn_0123456789abcdef0123456789abcdef/tto/join-status";
        TkOpenApiAuthenticationFilter filter = new TkOpenApiAuthenticationFilter(null, null, 8388608);
        assertFalse(filter.shouldNotFilter(new MockHttpServletRequest("POST", path)));
        assertEquals("tiktok-business.tto.read", ReflectionTestUtils.invokeMethod(filter, "requiredPermission", path));
        TkBusinessOpenOperations service = mock(TkBusinessOpenOperations.class);
        org.springframework.test.web.servlet.MockMvc mvc = MockMvcBuilders.standaloneSetup(
                new TkOpenTiktokBusinessOperationsController(service)).build();
        String invite = "https://www.tiktok.com/t/example/";
        TkOpenApiContext.set(new TkOpenApiPrincipal("client", "test", "*"), "test", true);
        try {
            mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"officialInviteLink\":\"" + invite + "\"}")).andExpect(status().isOk());
        } finally {
            TkOpenApiContext.clear();
        }
        org.mockito.Mockito.verify(service).read(null, "bizconn_0123456789abcdef0123456789abcdef",
                TkBusinessOpenOperation.JOIN_STATUS, java.util.Collections.singletonMap("officialInviteLink", invite));
    }
}
