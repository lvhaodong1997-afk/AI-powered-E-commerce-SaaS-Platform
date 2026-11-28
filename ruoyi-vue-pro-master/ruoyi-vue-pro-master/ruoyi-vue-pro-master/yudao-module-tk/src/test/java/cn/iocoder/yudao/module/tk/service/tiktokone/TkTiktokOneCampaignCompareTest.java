package cn.iocoder.yudao.module.tk.service.tiktokone;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TkTiktokOneCampaignCompareTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void doesNotClaimEqualityWithoutACampaignResponse() {
        TkTiktokOneCampaignCompare.Result result = TkTiktokOneCampaignCompare.compare(null, null);
        assertFalse(result.isCompared());
        assertFalse(result.isAnyOverlap());
        assertFalse(result.isClaimedEqual());
        assertTrue(result.getSummary().contains("不能断言"));
    }

    @Test
    void reportsOverlapWithoutClaimingTheShortLinkEqualsOfficialInviteLink() throws Exception {
        ObjectNode payload = mapper.createObjectNode();
        ObjectNode campaign = payload.putObject("data").putArray("campaigns").addObject();
        campaign.put("campaign_id", "7712041452847529997");
        campaign.put("partner_campaign_id", "7712051078573752328");
        campaign.put("tto_invite_link", "https://www.tiktok.com/t/otherCode/");
        TkTiktokOneCampaignCompare.Result result = TkTiktokOneCampaignCompare.compare(payload,
                TkTiktokOneInviteLinkRules.DEFAULT_REFERENCE_SHORT_LINK);
        assertTrue(result.isCompared());
        assertTrue(result.isAnyOverlap());
        assertFalse(result.isClaimedEqual());
        assertTrue(result.getCampaigns().get(0).getMatchReasons().contains("CAMPAIGN_ID"));
    }

    @Test
    void doesNotTreatUnrelatedCampaignsAsAMatch() throws Exception {
        ObjectNode campaign = mapper.createObjectNode();
        campaign.put("campaign_id", "111");
        campaign.put("invite_link", "https://www.tiktok.com/t/unrelated/");
        TkTiktokOneCampaignCompare.Result result = TkTiktokOneCampaignCompare.compare(campaign,
                TkTiktokOneInviteLinkRules.DEFAULT_REFERENCE_SHORT_LINK);
        assertTrue(result.isCompared());
        assertFalse(result.isAnyOverlap());
        assertFalse(result.isClaimedEqual());
    }
}
