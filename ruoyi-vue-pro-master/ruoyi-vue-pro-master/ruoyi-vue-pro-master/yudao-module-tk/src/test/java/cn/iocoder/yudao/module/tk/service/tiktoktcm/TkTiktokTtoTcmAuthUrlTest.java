package cn.iocoder.yudao.module.tk.service.tiktoktcm;

import cn.iocoder.yudao.module.tk.service.tiktokone.TkTiktokOneAttachRules;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TkTiktokTtoTcmAuthUrlTest {

    @Test
    void appendState_addsOrReplacesStateOnOfficialAdvertiserUrl() {
        String url = TkTiktokTtoTcmAuthServiceImpl.appendState(
                "https://ads.tiktok.com/marketing_api/auth?app_id=1&redirect_uri=https%3A%2F%2Fclipforgestudio.fnn.net.cn%2Fadmin-api%2Ftk%2Ftiktok-tto-tcm-auth%2Fcallback",
                "abc def");
        assertTrue(url.startsWith("https://ads.tiktok.com/marketing_api/auth?"));
        assertTrue(url.contains("app_id=1"));
        assertTrue(url.contains("state=abc+def") || url.contains("state=abc%20def"));
        String replaced = TkTiktokTtoTcmAuthServiceImpl.appendState(
                "https://business-api.tiktok.com/portal/auth?state=old", "new");
        assertTrue(replaced.contains("state=new"));
        assertFalse(replaced.contains("state=old"));
    }

    @Test
    void appendState_rejectsNonOfficialHosts() {
        assertThrows(IllegalArgumentException.class, () ->
                TkTiktokTtoTcmAuthServiceImpl.appendState("https://example.com/oauth", "s"));
        assertThrows(IllegalArgumentException.class, () ->
                TkTiktokTtoTcmAuthServiceImpl.appendState("http://ads.tiktok.com/marketing_api/auth", "s"));
    }

    @Test
    void tcmCallbackHasNoTrailingSlash_businessCallbackRequiresOne() {
        assertFalse(TkTiktokOneAttachRules.REGISTERED_TCM_CALLBACK.endsWith("/"));
        assertTrue(TkTiktokOneAttachRules.REGISTERED_BUSINESS_CALLBACK.endsWith("/callback/"));
    }
}
