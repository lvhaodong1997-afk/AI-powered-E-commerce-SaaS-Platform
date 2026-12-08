package cn.iocoder.yudao.module.tk.service.tiktokbusiness;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TkTiktokOneVerificationTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String POST = "7716743616554716430";
    private static final String PROJECT = "7716467419099824142";

    @Test
    void exactOfficialPostMatchWithNullAnchorConfirmsAssociationOnly() throws Exception {
        JsonNode campaign = JSON.readTree("{\"campaign_id\":\"" + PROJECT + "\",\"video_ids\":[\"" + POST
                + "\"],\"anchor_id\":null}");
        TkTiktokOneVerification.Result result = TkTiktokOneVerification.evaluate(campaign, POST);
        assertEquals(PROJECT, result.getCampaignId());
        assertEquals("ASSOCIATED", result.getAssociation());
        assertEquals("NOT_CONFIGURED", result.getAnchor());
    }

    @Test
    void absentAnchorIsUnknownAndDifferentPostDoesNotConfirm() throws Exception {
        JsonNode campaign = JSON.readTree("{\"campaign_id\":\"" + PROJECT + "\",\"video_ids\":[\"" + POST + "0\"]}");
        TkTiktokOneVerification.Result result = TkTiktokOneVerification.evaluate(campaign, POST);
        assertEquals("NOT_FOUND", result.getAssociation());
        assertEquals("UNKNOWN", result.getAnchor());
    }

    @Test
    void approvalIsNotViewerVerification() throws Exception {
        JsonNode response = JSON.readTree("{\"code\":0,\"data\":{\"anchors\":[{\"anchor_id\":\"100\",\"status\":\"APPROVED\"}]}}");
        assertEquals("APPROVED", TkTiktokOneVerification.anchorStatus(response, "100"));
        assertEquals("STATUS_UNAVAILABLE", TkTiktokOneVerification.anchorStatus(response, "101"));
        assertEquals("STATUS_UNAVAILABLE", TkTiktokOneVerification.anchorStatus(JSON.readTree("{\"code\":1}"), "100"));
    }
}
