package cn.iocoder.yudao.module.tk.service.tiktokone;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.TkTiktokOneCampaignCompareReqVO;
import cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkTiktokBusinessApiClient;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.invalidParamException;

@Service
@RequiredArgsConstructor
public class TkTiktokOneCampaignService {

    private final TkTiktokBusinessApiClient apiClient;

    public TkTiktokOneCampaignCompare.Result compare(TkTiktokOneCampaignCompareReqVO request) {
        TkTiktokOneCampaignCompareReqVO req = request == null ? new TkTiktokOneCampaignCompareReqVO() : request;
        JsonNode payload = parsePasted(req.getCampaignResponseJson());
        String fetchNote = null;
        boolean shouldFetch = req.isFetchLive()
                || (payload == null && StrUtil.isAllNotBlank(resolveToken(req), resolveAccountId(req)));
        if (shouldFetch) {
            try {
                payload = apiClient.listTcmCampaigns(resolveToken(req), resolveAccountId(req));
                fetchNote = "已实时调用 /tto/tcm/campaign/。";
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

    private String resolveToken(TkTiktokOneCampaignCompareReqVO req) {
        return StrUtil.blankToDefault(req.getAccessToken(), apiClient.getConfiguredTcmAccessToken());
    }

    private String resolveAccountId(TkTiktokOneCampaignCompareReqVO req) {
        return StrUtil.blankToDefault(req.getTtoTcmAccountId(), apiClient.getConfiguredTcmAccountId());
    }

    private String resolveReference(TkTiktokOneCampaignCompareReqVO req) {
        return StrUtil.blankToDefault(req.getReferenceLink(), TkTiktokOneInviteLinkRules.DEFAULT_REFERENCE_SHORT_LINK);
    }
}
