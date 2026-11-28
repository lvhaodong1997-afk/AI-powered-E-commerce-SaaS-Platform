package cn.iocoder.yudao.module.tk.service.tiktokone;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TkTiktokOneInviteLinkRulesTest {

    @Test
    void acceptsOfficialHttpsInviteHosts() {
        String url = TkTiktokOneInviteLinkRules.requireOfficialInviteLink(
                "https://www.tiktok.com/t/ZS9Pn7H4vtKmB-vLwqa/");
        assertEquals("https://www.tiktok.com/t/ZS9Pn7H4vtKmB-vLwqa/", url);
    }

    @Test
    void rejectsNonOfficialHostsAndUnsafeUrls() {
        for (String url : new String[]{
                "http://www.tiktok.com/t/abc",
                "https://www.tiktok.com.evil.test/t/abc",
                "https://x@www.tiktok.com/t/abc",
                "https://www.tiktok.com:8080/t/abc",
                "https://example.com/invite"
        }) {
            assertThrows(IllegalArgumentException.class, () -> TkTiktokOneInviteLinkRules.requireOfficialInviteLink(url), url);
        }
    }

    @Test
    void normalizesOptionalCampaignIds() {
        assertNull(TkTiktokOneInviteLinkRules.normalizeCampaignId("  "));
        assertEquals("7712041452847529997", TkTiktokOneInviteLinkRules.normalizeCampaignId(" 7712041452847529997 "));
        assertThrows(IllegalArgumentException.class, () -> TkTiktokOneInviteLinkRules.normalizeCampaignId("bad id"));
    }
}
