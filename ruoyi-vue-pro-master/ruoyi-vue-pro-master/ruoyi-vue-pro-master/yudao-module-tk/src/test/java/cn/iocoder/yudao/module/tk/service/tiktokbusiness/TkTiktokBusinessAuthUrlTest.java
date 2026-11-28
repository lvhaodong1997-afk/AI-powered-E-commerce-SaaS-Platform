package cn.iocoder.yudao.module.tk.service.tiktokbusiness;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TkTiktokBusinessAuthUrlTest {

    @Test
    void appendsStateToOfficialAuthorizeUrl() {
        String url = TkTiktokBusinessAuthServiceImpl.appendState(
                "https://business-api.tiktok.com/portal/auth?app_id=123", "abc");
        assertTrue(url.contains("app_id=123"));
        assertTrue(url.contains("state=abc"));
    }

    @Test
    void replacesExistingStateAndRejectsContentPostingStyleGuessesOnUnknownHosts() {
        String url = TkTiktokBusinessAuthServiceImpl.appendState(
                "https://ads.tiktok.com/portal/auth?state=old", "new");
        assertEquals("https://ads.tiktok.com/portal/auth?state=new", url);
        assertThrows(IllegalArgumentException.class, () -> TkTiktokBusinessAuthServiceImpl.appendState(
                "https://evil.example/auth", "x"));
    }
}
