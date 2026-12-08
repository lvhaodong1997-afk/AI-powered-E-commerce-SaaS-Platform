package cn.iocoder.yudao.module.tk.service.tiktokbusiness;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.Value;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

final class TkTiktokOneVerification {
    private TkTiktokOneVerification() {}

    static Result evaluate(JsonNode campaign, String postIds) {
        String id = exactId(campaign.path("campaign_id"));
        if (id == null) return new Result(null, "UNKNOWN", "UNKNOWN", null);
        Set<String> expected = new HashSet<>(Arrays.asList(postIds.split(",")));
        JsonNode videos = campaign.path("video_ids");
        String association = videos.isArray() ? "NOT_FOUND" : "UNKNOWN";
        for (JsonNode video : videos) {
            if (expected.contains(exactId(video))) {
                association = "ASSOCIATED";
                break;
            }
        }
        JsonNode anchor = campaign.path("anchor_id");
        String anchorId = exactId(anchor);
        return new Result(id, association, anchor.isNull() ? "NOT_CONFIGURED" :
                anchorId == null ? "UNKNOWN" : "CONFIGURED", anchorId);
    }

    static String anchorStatus(JsonNode response, String id) {
        if (!ok(response)) return "STATUS_UNAVAILABLE";
        for (JsonNode anchor : response.path("data").path("anchors")) {
            if (!id.equals(exactId(anchor.path("anchor_id")))) continue;
            String status = anchor.path("status").asText();
            switch (status) {
                case "DRAFT": case "CREATED": case "IN_REVIEW": case "APPROVED": case "REJECTED_BY_AUDIT":
                    return status;
                default: return "STATUS_UNAVAILABLE";
            }
        }
        return "STATUS_UNAVAILABLE";
    }

    static boolean ok(JsonNode response) {
        return !TkTiktokBusinessApiClient.isBusinessError(response) && "0".equals(response.path("code").asText());
    }

    static String exactId(JsonNode node) {
        String value = node.isTextual() || node.isIntegralNumber() ? node.asText() : "";
        return value.matches("[0-9]{1,32}") ? value : null;
    }

    @Value
    static class Result {
        String campaignId, association, anchor, anchorId;
    }
}
