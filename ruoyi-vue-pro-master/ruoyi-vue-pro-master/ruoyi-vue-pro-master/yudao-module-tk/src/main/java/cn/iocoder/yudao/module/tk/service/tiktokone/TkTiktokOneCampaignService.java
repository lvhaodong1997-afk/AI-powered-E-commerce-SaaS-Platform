package cn.iocoder.yudao.module.tk.service.tiktokone;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.TkTiktokOneCampaignCompareReqVO;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.TkTiktokOneOfficialCampaignListReqVO;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.TkTiktokOneOfficialCampaignVO;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokTtoTcmAccountDO;
import cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkTiktokBusinessApiClient;
import cn.iocoder.yudao.module.tk.service.tiktoktcm.TkTiktokTtoTcmAccountService;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;
import static cn.iocoder.yudao.module.tk.enums.ErrorCodeConstants.TK_TIKTOK_TTO_TCM_CONFIG_MISSING;

@Service
@RequiredArgsConstructor
public class TkTiktokOneCampaignService {

    private final TkTiktokBusinessApiClient apiClient;
    private final TkTiktokTtoTcmAccountService tcmAccountService;
    private final TkTiktokOnePublishService publishService;

    public TkTiktokOneCampaignCompare.Result compare(TkTiktokOneCampaignCompareReqVO request) {
        TkTiktokOneCampaignCompareReqVO req = request == null ? new TkTiktokOneCampaignCompareReqVO() : request;
        JsonNode payload = parsePasted(req.getCampaignResponseJson());
        String fetchNote = null;
        Credentials credentials = resolveCredentials(null, req.getAccessToken(), req.getTtoTcmAccountId());
        boolean shouldFetch = req.isFetchLive()
                || (payload == null && credentials.isComplete());
        if (shouldFetch) {
            if (!credentials.isComplete()) {
                return TkTiktokOneCampaignCompare.compare(payload, resolveReference(req))
                        .withSummary("未配置品牌 TCM 授权，无法实时调用 /tto/tcm/campaign/。请先完成品牌 TCM 授权，或粘贴官方 JSON。未拿到官方响应，不能断言项目二维码短链等于 tto_invite_link");
            }
            try {
                payload = apiClient.listTcmCampaigns(credentials.accessToken, credentials.ttoTcmAccountId,
                        null, null, 1, 5);
                fetchNote = "已实时调用 /tto/tcm/campaign/（来源：" + credentials.source + "）。";
            } catch (Exception ex) {
                if (payload == null) {
                    return TkTiktokOneCampaignCompare.compare(null, resolveReference(req))
                            .withSummary("未能实时调用 /tto/tcm/campaign/：" + ex.getMessage()
                                    + "。未拿到官方响应，不能断言项目二维码短链等于 tto_invite_link");
                }
                fetchNote = "实时调用失败，改为比对已粘贴的响应：" + ex.getMessage() + "。";
            }
        }
        TkTiktokOneCampaignCompare.Result result = TkTiktokOneCampaignCompare.compare(payload, resolveReference(req));
        return fetchNote == null ? result : result.withSummary(fetchNote + result.getSummary());
    }

    public OfficialCampaignPage listOfficial(TkTiktokOneOfficialCampaignListReqVO request) {
        TkTiktokOneOfficialCampaignListReqVO req = request == null ? new TkTiktokOneOfficialCampaignListReqVO() : request;
        Credentials credentials = resolveCredentials(req.getTcmAccountId(), null, null);
        if (!credentials.isComplete()) {
            throw exception(TK_TIKTOK_TTO_TCM_CONFIG_MISSING, "请先完成品牌 TCM 授权，或配置 TIKTOK_TTO_TCM 的 tto-tcm-account-id 与 access-token");
        }
        List<String> campaignIds = StrUtil.isBlank(req.getCampaignId()) ? null : Collections.singletonList(req.getCampaignId());
        JsonNode root = apiClient.listTcmCampaigns(credentials.accessToken, credentials.ttoTcmAccountId,
                campaignIds, req.getCampaignType(), req.getPage(), req.getPageSize());
        if (TkTiktokBusinessApiClient.isBusinessError(root)) {
            throw invalidParamException("调用 /tto/tcm/campaign/ 失败：" + root.path("message").asText("unknown"));
        }
        OfficialCampaignPage page = new OfficialCampaignPage();
        page.setSource(credentials.source);
        page.setTtoTcmAccountId(credentials.ttoTcmAccountId);
        page.setNote("以下 invite_link 来自官方 /tto/tcm/campaign/。不要把项目二维码短链 " + TkTiktokOneInviteLinkRules.DEFAULT_REFERENCE_SHORT_LINK + " 直接当作 tto_invite_link，除非比对命中。");
        JsonNode data = root.path("data");
        JsonNode campaigns = data.path("campaigns");
        if (campaigns.isArray()) {
            for (JsonNode item : campaigns) {
                TkTiktokOneOfficialCampaignVO vo = new TkTiktokOneOfficialCampaignVO();
                vo.setCampaignId(TkTiktokBusinessApiClient.firstText(item, "campaign_id", "campaignId"));
                vo.setCampaignName(TkTiktokBusinessApiClient.firstText(item, "campaign_name", "campaignName"));
                vo.setCampaignType(TkTiktokBusinessApiClient.firstText(item, "campaign_type", "campaignType"));
                vo.setBrandName(TkTiktokBusinessApiClient.firstText(item, "brand_name", "brandName"));
                vo.setInviteLink(TkTiktokBusinessApiClient.firstText(item, "invite_link", "inviteLink", "tto_invite_link"));
                vo.setCreateTime(TkTiktokBusinessApiClient.firstText(item, "create_time", "createTime"));
                vo.setHandleNames(item.path("handle_names").isArray() ? item.path("handle_names").toString()
                        : TkTiktokBusinessApiClient.firstText(item, "handle_names", "handleNames"));
                page.getCampaigns().add(vo);
            }
        }
        JsonNode pageInfo = data.path("page_info");
        page.setPage(pageInfo.path("page").asInt(req.getPage() == null ? 1 : req.getPage()));
        page.setPageSize(pageInfo.path("page_size").asInt(5));
        page.setTotalNumber(pageInfo.path("total_number").asInt(page.getCampaigns().size()));
        page.setTotalPage(pageInfo.path("total_page").asInt(1));
        return page;
    }

    public void applyOfficialInviteLink(Long onePublishId, TkTiktokOneOfficialCampaignVO campaign) {
        if (campaign == null || StrUtil.isBlank(campaign.getInviteLink())) {
            throw invalidParamException("请选择带有官方 invite_link 的营销活动");
        }
        publishService.saveInviteLink(onePublishId, campaign.getInviteLink(), campaign.getCampaignId(), null, "TCM_CAMPAIGN");
    }

    private JsonNode parsePasted(String json) {
        if (StrUtil.isBlank(json)) {
            return null;
        }
        try {
            return JsonUtils.getObjectMapper().readTree(json);
        } catch (Exception ex) {
            throw invalidParamException("粘贴的 /tto/tcm/campaign/ 响应不是合法 JSON");
        }
    }

    private Credentials resolveCredentials(Long localTcmAccountId, String oneShotToken, String oneShotAccountId) {
        if (StrUtil.isAllNotBlank(oneShotToken, oneShotAccountId)) {
            return new Credentials(oneShotToken, oneShotAccountId, "one-shot");
        }
        try {
            TkTiktokTtoTcmAccountDO account = localTcmAccountId != null
                    ? tcmAccountService.getAccount(localTcmAccountId)
                    : tcmAccountService.getAuthorizedAccount(null);
            if (account != null && "AUTHORIZED".equals(account.getAuthStatus())) {
                return new Credentials(tcmAccountService.getValidAccessToken(account.getId()),
                        account.getTtoTcmAccountId(), "brand-tcm-auth");
            }
        } catch (Exception ignored) {
            // fall back to config slots
        }
        String token = apiClient.getConfiguredTcmAccessToken();
        String accountId = apiClient.getConfiguredTcmAccountId();
        if (StrUtil.isAllNotBlank(token, accountId)) {
            return new Credentials(token, accountId, "config-slot");
        }
        return new Credentials(token, accountId, "none");
    }

    private String resolveReference(TkTiktokOneCampaignCompareReqVO req) {
        return StrUtil.blankToDefault(req.getReferenceLink(), TkTiktokOneInviteLinkRules.DEFAULT_REFERENCE_SHORT_LINK);
    }

    @Data
    public static class OfficialCampaignPage {
        private List<TkTiktokOneOfficialCampaignVO> campaigns = new ArrayList<>();
        private int page;
        private int pageSize;
        private int totalNumber;
        private int totalPage;
        private String ttoTcmAccountId;
        private String source;
        private String note;
    }

    private static final class Credentials {
        private final String accessToken;
        private final String ttoTcmAccountId;
        private final String source;

        private Credentials(String accessToken, String ttoTcmAccountId, String source) {
            this.accessToken = accessToken;
            this.ttoTcmAccountId = ttoTcmAccountId;
            this.source = source;
        }

        private boolean isComplete() {
            return StrUtil.isAllNotBlank(accessToken, ttoTcmAccountId);
        }
    }
}
