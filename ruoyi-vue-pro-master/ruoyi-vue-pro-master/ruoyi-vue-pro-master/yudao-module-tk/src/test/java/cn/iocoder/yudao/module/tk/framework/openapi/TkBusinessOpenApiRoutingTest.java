package cn.iocoder.yudao.module.tk.framework.openapi;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.util.ReflectionTestUtils;

import static org.junit.jupiter.api.Assertions.*;

class TkBusinessOpenApiRoutingTest {
    @Test
    void allBusinessRoutesRequireBusinessPermissionAndHmac() {
        TkOpenApiAuthenticationFilter filter = new TkOpenApiAuthenticationFilter(null, null, 8388608);
        String root = "/admin-api/tk/open/v1/tiktok-business/";
        assertFalse(filter.shouldNotFilter(new MockHttpServletRequest("POST", root + "publish/tasks")));
        assertFalse(filter.shouldNotFilter(new MockHttpServletRequest("GET", root + "connections")));
        assertEquals("tiktok-business.auth", ReflectionTestUtils.invokeMethod(filter, "requiredPermission", root + "connections"));
        assertEquals("tiktok-business.publish", ReflectionTestUtils.invokeMethod(filter, "requiredPermission", root + "publish/tasks"));
    }
}
